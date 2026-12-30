import json
import sys
from pathlib import Path

import numpy as np
import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "pipeline"))
sys.path.insert(0, str(ROOT / "bench"))

from drumpipe.events import DrumEvent, gm_note_to_class  # noqa: E402
from drumpipe.chart import build_chart, time_to_beat, write_midi  # noqa: E402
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

    def fake_process(song, out):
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


def test_crnn_maps_outputs_and_takes_listed_classes_from_baseline(tmp_path, monkeypatch):
    from drumpipe.transcribe import CrnnTranscriber

    with pytest.raises(FileNotFoundError):
        CrnnTranscriber(tmp_path)
    (tmp_path / "crnn-egmd.onnx").write_bytes(b"")
    meta = {"thresholds": {c: 0.5 for c in ("KD", "SD", "HH", "TT", "CY")}, "from_baseline": ["HH"]}
    (tmp_path / "crnn-egmd.json").write_text(json.dumps(meta))
    prob = np.zeros((401, 5), np.float32)
    prob[100, 3] = prob[200, 4] = prob[300, 2] = 0.9  # TT, CY, and an HH that must be ignored
    monkeypatch.setattr(CrnnTranscriber, "probabilities", lambda self, y: prob)
    import soundfile as sf
    sf.write(tmp_path / "d.wav", _synth_kit([(0.5, "HH"), (1.5, "HH")]), SR)
    got = CrnnTranscriber(tmp_path).transcribe(tmp_path / "d.wav")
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
