"""Fetch a subset of E-GMD (CC BY 4.0) and store features, without the 90 GB download.

The zip on Google's bucket allows range requests, so single WAV/MIDI files are
read straight out of it, turned into features and dropped. No audio is kept.

  python training/prepare_egmd.py --out <dir> --kits 3

Every performance is taken with `--kits` randomly drawn kits. The official
train/validation/test split is kept (it splits by performance, not by kit).
Resumable: finished files are skipped.
"""
from __future__ import annotations

import argparse
import csv
import io
import json
import random
import struct
import sys
import time
import urllib.request
import zlib
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "pipeline"))
from drumpipe.features import FPS, SR, band_magnitudes  # noqa: E402

BASE = "https://storage.googleapis.com/magentadata/datasets/e-gmd/v1.0.0/"
ZIP = BASE + "e-gmd-v1.0.0.zip"
CLASSES = ("KD", "SD", "HH", "TT", "CY")
# Roland TD-17 notes used by E-GMD (22/26 = hi-hat edge, 58 = low tom rim).
NOTES = {36: "KD", 35: "KD", 37: "SD", 38: "SD", 39: "SD", 40: "SD",
         22: "HH", 26: "HH", 42: "HH", 44: "HH", 46: "HH",
         41: "TT", 43: "TT", 45: "TT", 47: "TT", 48: "TT", 50: "TT", 58: "TT",
         49: "CY", 51: "CY", 52: "CY", 53: "CY", 55: "CY", 57: "CY", 59: "CY"}


def fetch(a: int, b: int, tries: int = 5) -> bytes:
    for k in range(tries):
        try:
            req = urllib.request.Request(ZIP, headers={"Range": f"bytes={a}-{b - 1}"})
            with urllib.request.urlopen(req, timeout=60) as r:
                data = r.read()
            if len(data) == b - a:
                return data
        except OSError:
            if k == tries - 1:
                raise
        time.sleep(2 ** k)
    raise OSError(f"short read at {a}")


def zip_index(cache: Path) -> dict:
    """name -> [offset, compressed size] from the zip64 central directory."""
    if cache.exists():
        return json.loads(cache.read_text())
    with urllib.request.urlopen(urllib.request.Request(ZIP, method="HEAD")) as r:
        size = int(r.headers["Content-Length"])
    tail = fetch(size - 200, size)
    i = tail.rfind(b"PK\x06\x07")
    eocd = struct.unpack("<Q", tail[i + 8:i + 16])[0]
    cd_size, cd_off = struct.unpack("<QQ", fetch(eocd + 40, eocd + 56))
    b, i, out = fetch(cd_off, cd_off + cd_size), 0, {}
    while b[i:i + 4] == b"PK\x01\x02":
        cs, us = struct.unpack("<II", b[i + 20:i + 28])
        nl, xl, cl = struct.unpack("<HHH", b[i + 28:i + 34])
        off = struct.unpack("<I", b[i + 42:i + 46])[0]
        name, x, k = b[i + 46:i + 46 + nl].decode(), b[i + 46 + nl:i + 46 + nl + xl], 0
        while k + 4 <= len(x):
            tag, ln = struct.unpack("<HH", x[k:k + 4])
            if tag == 1:  # zip64: only the fields that overflowed, in this order
                vals = list(struct.unpack(f"<{ln // 8}Q", x[k + 4:k + 4 + ln // 8 * 8]))
                if us == 0xFFFFFFFF:
                    us = vals.pop(0)
                if cs == 0xFFFFFFFF:
                    cs = vals.pop(0)
                if off == 0xFFFFFFFF:
                    off = vals.pop(0)
            k += 4 + ln
        out[name] = [off, cs]
        i += 46 + nl + xl + cl
    cache.write_text(json.dumps(out))
    return out


def read_member(off: int, csize: int) -> bytes:
    raw = fetch(off, off + 30 + 1024 + csize)
    nl, xl = struct.unpack("<HH", raw[26:30])
    body = raw[30 + nl + xl:30 + nl + xl + csize]
    return zlib.decompress(body, -15) if struct.unpack("<H", raw[8:10])[0] == 8 else body


def one(job) -> str:
    import mido
    import soundfile as sf

    out, wav_at, mid_at = job
    y, sr = sf.read(io.BytesIO(read_member(*wav_at)), dtype="float32", always_2d=True)
    y = y.mean(1)
    if sr != SR:
        import librosa
        y = librosa.resample(y, orig_sr=sr, target_sr=SR)
    mag = band_magnitudes(y)
    onsets, t = [], 0.0
    for m in mido.MidiFile(file=io.BytesIO(read_member(*mid_at))):
        t += m.time
        if m.type == "note_on" and m.velocity > 0 and m.note in NOTES and t * FPS < len(mag):
            onsets.append((t, CLASSES.index(NOTES[m.note]), m.velocity))
    tmp = out.with_suffix(".tmp.npz")
    np.savez(tmp, mag=mag.astype(np.float16), onsets=np.array(onsets, np.float32).reshape(-1, 3))
    tmp.replace(out)
    return out.name


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--kits", type=int, default=3, help="kits per performance")
    ap.add_argument("--workers", type=int, default=6)
    ap.add_argument("--limit", type=int, default=0)
    a = ap.parse_args()
    a.out.mkdir(parents=True, exist_ok=True)
    index = zip_index(a.out / "zipdir.json")
    with urllib.request.urlopen(BASE + "e-gmd-v1.0.0.csv") as r:
        rows = list(csv.DictReader(io.TextIOWrapper(r, "utf-8")))
    perf = {}
    for r in rows:
        perf.setdefault(r["id"], []).append(r)
    rng, jobs = random.Random(0), []
    for pid in sorted(perf):
        for r in rng.sample(perf[pid], a.kits):
            d = a.out / r["split"]
            d.mkdir(exist_ok=True)
            f = d / (pid.replace("/", "_") + "__" + str(r["kit_name"]).replace("/", "-").replace(" ", "_") + ".npz")
            if not f.exists():
                jobs.append((f, index["e-gmd-v1.0.0/" + r["audio_filename"]],
                             index["e-gmd-v1.0.0/" + r["midi_filename"]]))
    rng.shuffle(jobs)
    jobs = jobs[:a.limit or None]
    t0, bad = time.time(), 0
    with ProcessPoolExecutor(a.workers) as ex:
        futs = [ex.submit(one, j) for j in jobs]
        for i, f in enumerate(as_completed(futs), 1):
            try:
                f.result()
            except Exception as e:  # keep going; a rerun retries the failed ones
                bad += 1
                print("failed:", repr(e), flush=True)
            if i % 200 == 0 or i == len(jobs):
                print(f"{i}/{len(jobs)} {time.time() - t0:.0f}s failed={bad}", flush=True)


if __name__ == "__main__":
    main()
