"""Desktop measurement tool: transcription accuracy on MDB Drums.

MDB Drums (CC BY-NC-SA 4.0, real MedleyDB recordings) is not in the repo:
  git clone https://github.com/CarlSouthall/MDBDrums  ->  set DRUM_DATA to it.

Usage:
  python bench/run_bench.py --name baseline-drumonly --input drum_only
  python bench/run_bench.py --name demucs-baseline --input full_mix --separator demucs

Writes bench/runs/<name>/results.jsonl (one line per track, appended as each
track finishes; reruns skip done tracks), raw/<track>.json (all predicted
events, so scoring can change without rerunning models) and report.md.
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "pipeline"))

from drumpipe.events import DrumEvent  # noqa: E402
from drumpipe.process import DEFAULTS  # noqa: E402
from drumpipe.separate import SEPARATORS  # noqa: E402
from drumpipe.transcribe import TRANSCRIBERS  # noqa: E402

CLASSES = ("KD", "SD", "HH", "TT", "CY")
MAIN = ("KD", "SD", "HH")  # the "what counts as worse" classes, see CLAUDE.md
WINDOW = 0.05  # onset tolerance in seconds (standard for drum transcription)


def mdb_root() -> Path:
    root = Path(os.environ.get("DRUM_DATA", "")) / "MDB Drums"
    if not root.is_dir():
        sys.exit("set DRUM_DATA to the MDBDrums clone (folder containing 'MDB Drums')")
    return root


def load_reference(path: Path) -> list[DrumEvent]:
    out = []
    for line in path.read_text().splitlines():
        parts = line.split()
        if len(parts) >= 2:
            out.append(DrumEvent(float(parts[0]), parts[1]))
    return out


def f_measure(ref: np.ndarray, est: np.ndarray, window: float = WINDOW):
    """Greedy one-to-one onset matching. Returns (f, precision, recall, hits)."""
    ref, est = np.sort(ref), np.sort(est)
    if len(ref) == 0 and len(est) == 0:
        return None
    hits, j, used = 0, 0, np.zeros(len(est), bool)
    for r in ref:
        while j < len(est) and est[j] < r - window:
            j += 1
        k = j
        best = None
        while k < len(est) and est[k] <= r + window:
            if not used[k] and (best is None or abs(est[k] - r) < abs(est[best] - r)):
                best = k
            k += 1
        if best is not None:
            used[best] = True
            hits += 1
    p = hits / len(est) if len(est) else 0.0
    rc = hits / len(ref) if len(ref) else 0.0
    f = 2 * p * rc / (p + rc) if p + rc else 0.0
    return f, p, rc, hits


def score(ref: list[DrumEvent], est: list[DrumEvent]) -> dict:
    out = {}
    for c in CLASSES:
        r = np.array([e.time for e in ref if e.instrument == c])
        e = np.array([x.time for x in est if x.instrument == c])
        m = f_measure(r, e)
        if m is not None:
            out[c] = {"f": round(m[0], 4), "p": round(m[1], 4), "r": round(m[2], 4),
                      "n_ref": int(len(r)), "n_est": int(len(e))}
    return out


def pooled(rows: list[dict], c: str) -> tuple[float, int, int, int]:
    """(F, reference hits, hits found, false hits) over all tracks together."""
    vals = [r["scores"][c] for r in rows if c in r["scores"]]
    n_ref, n_est = sum(v["n_ref"] for v in vals), sum(v["n_est"] for v in vals)
    found = sum(round(v["r"] * v["n_ref"]) for v in vals)
    return (2 * found / (n_ref + n_est) if n_ref + n_est else 0.0), n_ref, found, n_est - found


def load_rows(run_dir: Path) -> list[dict]:
    """Finished tracks. A last line cut off by a killed run is skipped, so that track runs again."""
    path = run_dir / "results.jsonl"
    if not path.exists():
        return []
    lines = [l for l in path.read_text(encoding="utf-8").splitlines() if l.strip()]
    rows = []
    for i, line in enumerate(lines):
        try:
            rows.append(json.loads(line))
        except ValueError:
            if i != len(lines) - 1:
                raise
    return rows


def write_report(run_dir: Path, config: dict) -> str:
    rows = load_rows(run_dir)
    same = all(config.get(k) == v for k, v in DEFAULTS.items() if k in config)
    lines = [f"Config: {json.dumps(config, sort_keys=True)} "
             f"({'matches' if same else 'differs from'} app defaults {json.dumps(DEFAULTS, sort_keys=True)})",
             "", f"Tracks: {len(rows)}", "",
             "Mean = average over tracks that contain the class. Pooled F counts all hits of all "
             "tracks together, so false hits in tracks without the class count too.", "",
             "| Class | mean F | mean P | mean R | tracks | pooled F | hits | found | false |",
             "|---|---|---|---|---|---|---|---|---|"]
    for c in CLASSES:
        vals = [r["scores"][c] for r in rows if c in r["scores"] and r["scores"][c]["n_ref"]]
        if vals:
            lines.append(f"| {c} | {np.mean([v['f'] for v in vals]):.3f} | "
                         f"{np.mean([v['p'] for v in vals]):.3f} | "
                         f"{np.mean([v['r'] for v in vals]):.3f} | {len(vals)} | "
                         "{:.3f} | {} | {} | {} |".format(*pooled(rows, c)))
    lines += ["", "| Track | " + " | ".join(CLASSES) + " | sec |", "|---|" + "---|" * (len(CLASSES) + 1)]
    for r in rows:
        cells = [f"{r['scores'][c]['f']:.2f}" if c in r["scores"] and r["scores"][c]["n_ref"] else "-"
                 for c in CLASSES]
        lines.append(f"| {r['track']} | " + " | ".join(cells) + f" | {r['seconds']:.1f} |")
    text = "\n".join(lines) + "\n"
    (run_dir / "report.md").write_text(text)
    return text


def summary(run_dir: Path) -> dict:
    rows = load_rows(run_dir)
    return {c: float(np.mean([r["scores"][c]["f"] for r in rows
                              if c in r["scores"] and r["scores"][c]["n_ref"]]))
            for c in MAIN}


def compare(before: Path, after: Path) -> int:
    """Exit 1 if `after` is worse than `before` on any main class (> 1 point)."""
    tb, ta = ({r["track"] for r in load_rows(d)} for d in (before, after))
    if not tb or tb != ta:
        sys.exit(f"can't compare: {len(tb)} vs {len(ta)} tracks, and both runs need the same ones "
                 f"(only in one: {sorted(tb ^ ta)[:5]})")
    b, a = summary(before), summary(after)
    worse = False
    for c in MAIN:
        d = a[c] - b[c]
        flag = "WORSE" if d < -0.01 else ""
        worse |= bool(flag)
        print(f"{c}: {b[c]:.3f} -> {a[c]:.3f} ({d:+.3f}) {flag}")
    print("verdict:", "do not adopt" if worse else "ok")
    return 1 if worse else 0


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--name")
    ap.add_argument("--input", choices=("drum_only", "full_mix"), default="full_mix")
    ap.add_argument("--separator", choices=sorted(SEPARATORS), default=DEFAULTS["separator"])
    ap.add_argument("--transcriber", choices=sorted(TRANSCRIBERS), default=DEFAULTS["transcriber"])
    ap.add_argument("--limit", type=int, default=0, help="first N tracks only (quick check)")
    ap.add_argument("--compare", nargs=2, metavar=("BEFORE", "AFTER"), help="compare two run names")
    a = ap.parse_args(argv)

    runs = Path(__file__).resolve().parent / "runs"
    if a.compare:
        sys.exit(compare(runs / a.compare[0], runs / a.compare[1]))

    if not a.name:
        sys.exit("--name is required")
    if a.input == "drum_only" and a.separator != "none":
        sys.exit("drum_only input is already a drum stem: use --separator none")

    root = mdb_root()
    run_dir = runs / a.name
    (run_dir / "raw").mkdir(parents=True, exist_ok=True)
    sep, tr = SEPARATORS[a.separator](), TRANSCRIBERS[a.transcriber]()
    config = {**sep.config(), **tr.config(), "input": a.input, "window": WINDOW}
    config = json.loads(json.dumps(config))  # as it reads back from disk (tuples become lists)
    results, config_path = run_dir / "results.jsonl", run_dir / "config.json"
    rows = load_rows(run_dir)
    if rows and config_path.exists() and json.loads(config_path.read_text()) != config:
        sys.exit(f"run {a.name!r} already has results with another config: use a new --name")
    config_path.write_text(json.dumps(config, indent=1))
    if results.exists():  # drop a half-written last line before appending
        results.write_text("".join(json.dumps(r) + "\n" for r in rows), encoding="utf-8")
    done = {r["track"] for r in rows}

    suffix = "_Drum.wav" if a.input == "drum_only" else "_MIX.wav"
    tracks = sorted((root / "audio" / a.input).glob(f"*{suffix}"))
    if a.limit:
        tracks = tracks[: a.limit]
    for wav in tracks:
        name = wav.name[: -len(suffix)]
        if name in done:
            continue
        t0 = time.time()
        stems = sep.separate(wav, run_dir / "stems" / name)
        est = tr.transcribe(stems.drums)
        ref = load_reference(root / "annotations" / "class" / f"{name}_class.txt")
        (run_dir / "raw" / f"{name}.json").write_text(json.dumps([e.to_dict() for e in est]))
        row = {"track": name, "seconds": round(time.time() - t0, 2), "scores": score(ref, est)}
        with results.open("a") as f:
            f.write(json.dumps(row) + "\n")
        print(name, {c: v["f"] for c, v in row["scores"].items()}, flush=True)
    print(write_report(run_dir, config))


if __name__ == "__main__":
    main()
