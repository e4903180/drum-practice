"""Drumless backing clips for augmentation, built from NSynth notes (CC BY 4.0).

A drum stem from Demucs still carries traces of bass, guitar and vocals. Adding
quiet (sometimes loud) pitched music during training teaches the network to
ignore it. Only features are written.

  python training/prepare_backing.py --nsynth nsynth-valid.jsonwav.tar.gz --out <features dir>/backing.npy
"""
from __future__ import annotations

import argparse
import io
import random
import sys
import tarfile
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "pipeline"))
from drumpipe.features import FPS, SR, band_magnitudes  # noqa: E402

SR_IN, SECONDS = 16000, 8


def clip(notes: dict, rng: random.Random) -> np.ndarray:
    """Bass line + chords + melody in a random key and tempo."""
    y = np.zeros(SR_IN * SECONDS + SR_IN * 5, np.float32)
    root, step = rng.randrange(12), 60 / rng.uniform(70, 180) / 2
    scale = [(root + d) % 12 for d in rng.choice([(0, 2, 4, 5, 7, 9, 11), (0, 2, 3, 5, 7, 8, 10)])]

    def line(families, lo, hi, every, chord, gain):
        inst = rng.choice([k for k in notes if k[0] in families])
        pool = [n for n in notes[inst] if lo <= n[0] <= hi and n[0] % 12 in scale]
        if not pool:
            return
        t = rng.uniform(0, step)
        while t < SECONDS:
            if rng.random() < 0.8:
                length = int(every * step * rng.uniform(0.5, 1.1) * SR_IN)
                for _, raw in rng.sample(pool, min(chord, len(pool))):
                    s = np.frombuffer(raw, "<i2")[:length].astype(np.float32) / 32768
                    fade = min(400, len(s))
                    s[-fade:] *= np.linspace(1, 0, fade)
                    i = int(t * SR_IN)
                    y[i:i + len(s)] += gain * s
            t += every * step

    line(("bass",), 24, 52, rng.choice([1, 2]), 1, rng.uniform(0.5, 1.2))
    line(("guitar", "keyboard", "organ", "string"), 45, 76, rng.choice([1, 2, 4, 8]), 3, rng.uniform(0.2, 0.7))
    if rng.random() < 0.7:
        line(("vocal", "reed", "brass", "flute", "synth", "guitar", "mallet"), 55, 90, rng.choice([1, 2]), 1,
             rng.uniform(0.3, 1.0))
    return y[:SR_IN * SECONDS]


def main():
    import librosa
    import soundfile as sf

    ap = argparse.ArgumentParser()
    ap.add_argument("--nsynth", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--clips", type=int, default=1500)
    a = ap.parse_args()
    notes: dict = {}
    with tarfile.open(a.nsynth) as tar:
        for m in tar:  # e.g. nsynth-valid/audio/bass_synthetic_033-060-100.wav
            if m.isfile() and m.name.endswith(".wav"):
                inst, pitch, _ = Path(m.name).stem.rsplit("-", 2)
                pcm, sr = sf.read(io.BytesIO(tar.extractfile(m).read()), dtype="int16")
                assert sr == SR_IN and pcm.ndim == 1
                notes.setdefault((inst.split("_")[0], inst), []).append((int(pitch), pcm.tobytes()))
    print(sum(map(len, notes.values())), "notes,", len(notes), "instruments", flush=True)
    rng, out = random.Random(0), []
    for _ in range(a.clips):
        y = librosa.resample(clip(notes, rng), orig_sr=SR_IN, target_sr=SR)
        out.append(band_magnitudes(y)[:SECONDS * FPS].astype(np.float16))
    bank = np.stack(out)
    np.save(a.out, bank)
    print("saved", bank.shape)


if __name__ == "__main__":
    main()
