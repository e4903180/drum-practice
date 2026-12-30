import json
import sys
from pathlib import Path

import numpy as np
import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "pipeline"))
sys.path.insert(0, str(ROOT / "bench"))

from drumpipe.events import DrumEvent, gm_note_to_class  # noqa: E402
from drumpipe.chart import build_chart, time_to_beat, write_chart_json, write_midi  # noqa: E402
from drumpipe.transcribe import BaselineTranscriber, events_from_midi  # noqa: E402
from drumpipe.separate import mix_stems  # noqa: E402
import run_bench  # noqa: E402

SR = 44100


def test_event_validation():
    with pytest.raises(ValueError):
        DrumEvent(0.0, "XX")
    with pytest.raises(ValueError):
        DrumEvent(-1.0, "KD")


def test_gm_mapping():
    assert gm_note_to_class(36) == "KD"
    assert gm_note_to_class(46) == "HH"
    assert gm_note_to_class(51) == "CY"
    assert gm_note_to_class(48) == "TT"
    assert gm_note_to_class(81) == "OT"


def test_time_to_beat_interpolates_and_extrapolates():
    beats = np.array([1.0, 1.5, 2.0])
    np.testing.assert_allclose(time_to_beat([1.0, 1.25, 2.0, 2.25, 0.75], beats),
                               [0, 0.5, 2, 2.5, -0.5])


def test_chart_quantises_to_sixteenths_and_dedups():
    beats = np.arange(0, 4, 0.5)  # 120 bpm
    ev = [DrumEvent(0.01, "KD"), DrumEvent(0.13, "HH"), DrumEvent(0.135, "HH"),
          DrumEvent(0.5, "SD")]
    chart = build_chart(ev, beats)
    assert chart["tempoBpm"] == 120.0
    got = [(e["beat"], e["instrument"]) for e in chart["events"]]
    assert got == [(0.0, "KD"), (0.25, "HH"), (1.0, "SD")]
    json.dumps(chart)  # serialisable


def test_midi_roundtrip(tmp_path):
    ev = [DrumEvent(0.0, "KD", 100), DrumEvent(0.25, "HH", 80), DrumEvent(0.5, "SD", 110)]
    write_midi(ev, tmp_path / "d.mid", bpm=120)
    back = events_from_midi(tmp_path / "d.mid")
    assert [e.instrument for e in back] == ["KD", "HH", "SD"]
    np.testing.assert_allclose([e.time for e in back], [0.0, 0.25, 0.5], atol=0.002)


def _synth_kit(hits, dur=4.0):
    """Synthetic drum hits: kick = 60 Hz sine burst, hi-hat = high-passed noise."""
    rng = np.random.default_rng(0)
    y = np.zeros(int(dur * SR))
    n = int(0.15 * SR)
    t = np.arange(n) / SR
    env = np.exp(-t * 30)
    kick = np.sin(2 * np.pi * 60 * t) * env
    noise = rng.standard_normal(n)
    hat = np.diff(np.concatenate([[0], noise])) * np.exp(-t * 80) * 0.3
    for time, inst in hits:
        i = int(time * SR)
        y[i:i + n] += kick if inst == "KD" else hat
    return y


def test_baseline_finds_synthetic_kicks_and_hats():
    hits = [(0.5 + i * 0.5, "KD") for i in range(6)] + [(0.75 + i * 0.5, "HH") for i in range(6)]
    est = BaselineTranscriber().transcribe_array(_synth_kit(hits), SR)
    ref = [DrumEvent(t, i) for t, i in hits]
    s = run_bench.score(ref, est)
    assert s["KD"]["f"] >= 0.9
    assert s["HH"]["f"] >= 0.9


def test_f_measure():
    f, p, r, hits = run_bench.f_measure(np.array([1.0, 2.0]), np.array([1.02, 2.2, 3.0]))
    assert hits == 1 and p == pytest.approx(1 / 3) and r == 0.5


def test_mix_stems(tmp_path):
    import soundfile as sf
    a = np.full((100, 2), 0.6)
    sf.write(tmp_path / "a.wav", a, SR)
    sf.write(tmp_path / "b.wav", a, SR)
    mix_stems([tmp_path / "a.wav", tmp_path / "b.wav"], tmp_path / "m.wav")
    m, _ = sf.read(tmp_path / "m.wav")
    assert np.abs(m).max() <= 1.0 and np.abs(m).max() > 0.99


def test_server_job_flow(tmp_path, monkeypatch):
    import time
    monkeypatch.setenv("DRUM_JOBS", str(tmp_path))
    import importlib
    import drumpipe.server as server
    server = importlib.reload(server)

    def fake_process(song, out, title=None):
        out.mkdir(parents=True)
        (out / "chart.json").write_text('{"version": 1}')
        return {"chart": str(out / "chart.json"), "midi": None, "drums": None, "backing": None}

    monkeypatch.setattr(server, "process_song", fake_process)
    from fastapi.testclient import TestClient
    c = TestClient(server.app)
    assert c.post("/jobs", files={"file": ("x.exe", b"1")}).status_code == 415
    job = c.post("/jobs", files={"file": ("song.wav", b"RIFF")}).json()["id"]
    for _ in range(50):
        if c.get(f"/jobs/{job}").json()["status"] == "done":
            break
        time.sleep(0.05)
    assert c.get(f"/jobs/{job}/chart").json() == {"version": 1}
    assert c.get(f"/jobs/{job}/backing").status_code == 409
    assert c.get("/jobs/../etc").status_code == 404


def test_chart_grid_starts_at_or_before_zero():
    beats = np.array([1.0, 1.5, 2.0, 2.5])
    chart = build_chart([DrumEvent(0.0, "KD"), DrumEvent(1.0, "SD")], beats)
    assert chart["beats"][0] <= 0.0 + 1e-9
    assert all(e["beat"] >= 0 for e in chart["events"])
    assert [e["beat"] for e in chart["events"]] == [0.0, 2.0]


def test_roland_edge_and_rim_notes():
    assert gm_note_to_class(22) == gm_note_to_class(26) == "HH"
    assert gm_note_to_class(58) == "TT"


def test_band_magnitudes_timing_and_level_independence():
    from drumpipe.features import FPS, N_BANDS, band_magnitudes

    y = _synth_kit([(1.0, "KD")], dur=2.0)
    a, b = band_magnitudes(y), band_magnitudes(y * 0.1)
    assert a.shape == (201, N_BANDS)
    np.testing.assert_allclose(a, b, rtol=1e-3, atol=1e-3)
    rise = np.diff(a.sum(1)).argmax() + 1
    assert abs(rise / FPS - 1.0) <= 0.03


def test_pick_peaks_keeps_the_higher_of_two_close_peaks():
    from drumpipe.transcribe import pick_peaks

    p = np.zeros(50)
    p[10], p[12], p[30], p[40] = 0.6, 0.8, 0.9, 0.2
    assert pick_peaks(p, 0.5).tolist() == [12, 30]


def test_crnn_maps_outputs_and_can_keep_the_baseline_hihat(tmp_path, monkeypatch):
    from drumpipe.transcribe import CrnnBaselineHihatTranscriber, CrnnTranscriber

    with pytest.raises(FileNotFoundError):
        CrnnTranscriber(tmp_path)
    (tmp_path / "crnn-egmd.onnx").write_bytes(b"")
    meta = {"thresholds": {c: 0.5 for c in ("KD", "SD", "HH", "TT", "CY")}}
    (tmp_path / "crnn-egmd.json").write_text(json.dumps(meta))
    prob = np.zeros((401, 5), np.float32)
    prob[100, 3] = prob[200, 4] = prob[300, 2] = 0.9  # TT, CY, and an HH that must be ignored
    monkeypatch.setattr(CrnnTranscriber, "probabilities", lambda self, y: prob)
    import soundfile as sf
    sf.write(tmp_path / "d.wav", _synth_kit([(0.5, "HH"), (1.5, "HH")]), SR)
    got = CrnnTranscriber(tmp_path).transcribe(tmp_path / "d.wav")
    assert [(e.time, e.instrument) for e in got] == [(1.0, "TT"), (2.0, "CY"), (3.0, "HH")]
    got = CrnnBaselineHihatTranscriber(tmp_path).transcribe(tmp_path / "d.wav")
    assert [(e.time, e.instrument) for e in got if e.instrument != "HH"] == [(1.0, "TT"), (2.0, "CY")]
    hh = [e.time for e in got if e.instrument == "HH"]
    np.testing.assert_allclose(hh, [0.5, 1.5], atol=0.03)


def test_pooled_score_counts_false_hits_in_tracks_without_the_class():
    ref_a = [DrumEvent(1.0, "TT"), DrumEvent(2.0, "TT")]
    est_a = [DrumEvent(1.0, "TT"), DrumEvent(2.0, "TT")]
    rows = [{"scores": run_bench.score(ref_a, est_a)},
            {"scores": run_bench.score([DrumEvent(1.0, "KD")], [DrumEvent(3.0, "TT"), DrumEvent(4.0, "TT")])}]
    f, n_ref, found, false = run_bench.pooled(rows, "TT")
    assert (n_ref, found, false) == (2, 2, 2)
    assert f == pytest.approx(2 * 2 / (2 + 4))


JOB = "a" * 32


def _load_server(tmp_path, monkeypatch, process=None):
    """A fresh server module on tmp_path, with a fake process_song."""
    import importlib
    import drumpipe.process as process_mod
    monkeypatch.setenv("DRUM_JOBS", str(tmp_path))
    # patched before the reload, so jobs resumed at import use it too
    monkeypatch.setattr(process_mod, "process_song",
                        process or (lambda song, out, **kw: {"chart": None}))
    import drumpipe.server as server
    server = importlib.reload(server)
    from fastapi.testclient import TestClient
    return server, TestClient(server.app)


def _wait(client, job, *states):
    import time
    for _ in range(100):
        s = client.get(f"/jobs/{job}").json()
        if s["status"] in states:
            return s
        time.sleep(0.02)
    pytest.fail(f"job stayed {s}")


def _old_job(tmp_path, **status):
    d = tmp_path / JOB
    d.mkdir()
    (d / "input.wav").write_bytes(b"x")
    (d / "status.json").write_text(json.dumps(status))


@pytest.mark.parametrize("state", ["queued", "running"])
def test_server_resumes_unfinished_jobs_after_restart(tmp_path, monkeypatch, state):
    _old_job(tmp_path, status=state)
    _, c = _load_server(tmp_path, monkeypatch)
    assert _wait(c, JOB, "done")["attempts"] == 1


def test_server_gives_up_on_a_job_that_keeps_killing_it(tmp_path, monkeypatch):
    _old_job(tmp_path, status="running", attempts=2)
    _, c = _load_server(tmp_path, monkeypatch)
    assert "server stopped" in _wait(c, JOB, "failed")["error"]


def test_server_reports_failure_and_keeps_working(tmp_path, monkeypatch):
    def process(song, out, **kw):
        if song.read_bytes() == b"bad":
            raise RuntimeError("no drums")
        return {"chart": None}

    server, c = _load_server(tmp_path, monkeypatch, process)
    bad = c.post("/jobs", files={"file": ("s.wav", b"bad")}).json()["id"]
    assert _wait(c, bad, "failed")["error"] == "no drums"

    # the status file can't be written (disk full): the worker must survive
    real = server._set_status

    def full_disk(job, **kw):
        if kw.get("status") != "queued":
            raise OSError("disk full")
        real(job, **kw)

    monkeypatch.setattr(server, "_set_status", full_disk)
    c.post("/jobs", files={"file": ("s.wav", b"ok")})
    server._q.join()
    monkeypatch.setattr(server, "_set_status", real)
    ok = c.post("/jobs", files={"file": ("s.wav", b"ok")}).json()["id"]
    _wait(c, ok, "done")


def test_server_rejected_uploads_leave_nothing_behind(tmp_path, monkeypatch):
    server, c = _load_server(tmp_path, monkeypatch)
    monkeypatch.setattr(server, "MAX_BYTES", 10)
    assert c.post("/jobs", files={"file": ("s.wav", b"0" * 50)}).status_code == 413
    assert c.post("/jobs", files={"file": ("s.wav", b"")}).status_code == 400
    # refused from Content-Length alone, before the body is read
    big = b"0" * (server.FORM_OVERHEAD + 100)
    assert c.post("/jobs", files={"file": ("s.exe", big)}).status_code == 413
    assert list(tmp_path.iterdir()) == []


def test_server_token(tmp_path, monkeypatch):
    _, c = _load_server(tmp_path, monkeypatch)
    monkeypatch.setenv("DRUM_TOKEN", "密碼")
    assert c.get(f"/jobs/{JOB}").status_code == 401
    assert c.get(f"/jobs/{JOB}", headers={"Authorization": "Bearer x"}).status_code == 401
    monkeypatch.setenv("DRUM_TOKEN", "abc")
    assert c.get(f"/jobs/{JOB}", headers={"Authorization": "Bearer abc"}).status_code == 404


@pytest.mark.parametrize("audio", ["silence", "one_hit", "tiny"])
def test_songs_without_a_beat_still_give_an_openable_chart(tmp_path, audio):
    import soundfile as sf
    from drumpipe.process import process_song
    y = {"silence": np.zeros(SR * 3), "tiny": np.zeros(300),
         "one_hit": _synth_kit([(1.0, "KD")], dur=2.0)}[audio]
    sf.write(tmp_path / "s.wav", y, SR)
    out = process_song(tmp_path / "s.wav", tmp_path / "out", separator="none")
    chart = json.loads(Path(out["chart"]).read_text(encoding="utf-8"))
    assert len(chart["beats"]) >= 2 and np.all(np.diff(chart["beats"]) > 0)


def test_chart_json_is_utf8_whatever_the_locale(tmp_path, monkeypatch):
    # Windows (zh-TW) uses cp950 when no encoding is given.
    real = Path.write_text
    monkeypatch.setattr(Path, "write_text",
                        lambda self, s, encoding="cp950", **kw: real(self, s, encoding=encoding, **kw))
    title = "夜に駆ける 小幸運 😀"
    write_chart_json(build_chart([], np.arange(0, 2, 0.5), title=title), tmp_path / "c.json")
    assert json.loads((tmp_path / "c.json").read_bytes().decode("utf-8"))["title"] == title


def test_server_passes_the_song_title(tmp_path, monkeypatch):
    seen = []
    _, c = _load_server(tmp_path, monkeypatch, lambda song, out, title=None: seen.append(title) or {"chart": None})
    job = c.post("/jobs", files={"file": ("小幸運.mp3", b"x")}).json()["id"]
    _wait(c, job, "done")
    assert seen == ["小幸運"]


def _bench_run(d, scores, tail=""):
    d.mkdir()
    rows = [{"track": t, "seconds": 1.0,
             "scores": {c: {"f": f, "p": f, "r": f, "n_ref": 3, "n_est": 3} for c in run_bench.MAIN}}
            for t, f in scores.items()]
    (d / "results.jsonl").write_text("".join(json.dumps(r) + "\n" for r in rows) + tail)
    return d


def test_bench_compare_flags_worse_and_needs_the_same_tracks(tmp_path):
    before = _bench_run(tmp_path / "b", {"A": 0.9, "B": 0.1})
    assert run_bench.compare(before, _bench_run(tmp_path / "w", {"A": 0.8, "B": 0.1})) == 1
    assert run_bench.compare(before, _bench_run(tmp_path / "s", {"A": 0.9, "B": 0.1})) == 0
    # worse on A, but the mean looks better because B is missing
    with pytest.raises(SystemExit, match="can't compare"):
        run_bench.compare(before, _bench_run(tmp_path / "m", {"A": 0.7}))
    with pytest.raises(SystemExit, match="can't compare"):
        run_bench.compare(before, _bench_run(tmp_path / "e", {}))


def test_bench_ignores_only_a_cut_off_last_line(tmp_path):
    d = _bench_run(tmp_path / "r", {"A": 0.5}, tail='{"track": "B", "sco')
    assert [r["track"] for r in run_bench.load_rows(d)] == ["A"]
    (d / "results.jsonl").write_text('{"tr\n{"track": "A"}\n')
    with pytest.raises(ValueError):
        run_bench.load_rows(d)


def test_bench_resume_refuses_another_config(tmp_path, monkeypatch):
    import soundfile as sf
    data = tmp_path / "data" / "MDB Drums"
    (data / "audio" / "drum_only").mkdir(parents=True)
    (data / "annotations" / "class").mkdir(parents=True)
    sf.write(data / "audio" / "drum_only" / "T_Drum.wav", _synth_kit([(1.0, "KD")], dur=2.0), SR)
    (data / "annotations" / "class" / "T_class.txt").write_text("1.0 KD\n")
    monkeypatch.setenv("DRUM_DATA", str(tmp_path / "data"))
    monkeypatch.setattr(run_bench, "__file__", str(tmp_path / "bench" / "run_bench.py"))
    args = ["--name", "r", "--input", "drum_only", "--separator", "none"]
    run_bench.main(args)
    results = tmp_path / "bench" / "runs" / "r" / "results.jsonl"
    first = results.read_text()
    with results.open("a") as f:
        f.write('{"track": "half')  # killed while writing
    run_bench.main(args)  # resumes: nothing left to do
    assert results.read_text() == first
    monkeypatch.setattr(run_bench, "WINDOW", 0.03)
    with pytest.raises(SystemExit, match="another config"):
        run_bench.main(args)
