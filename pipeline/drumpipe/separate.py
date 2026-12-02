"""Source separation: full song -> drum stem + drumless backing track.

- DemucsSeparator: python-audio-separator (MIT) with a Demucs model. It
  downloads model weights on first use and wants a GPU, so it runs on the GPU PC.
- PassthroughSeparator: for inputs that are already drum stems (bench on
  MDB Drums `drum_only`). It has no backing output.
"""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import numpy as np


@dataclass
class Stems:
    drums: Path
    backing: Path | None  # mix minus drums; None if not produced


class Separator:
    name = "base"

    def config(self) -> dict:
        return {"separator": self.name}

    def separate(self, song: Path, out_dir: Path) -> Stems:
        raise NotImplementedError


class PassthroughSeparator(Separator):
    name = "none"

    def separate(self, song: Path, out_dir: Path) -> Stems:
        return Stems(drums=Path(song), backing=None)


class DemucsSeparator(Separator):
    name = "demucs"

    def __init__(self, model: str = "htdemucs_ft.yaml"):
        self.model = model

    def config(self) -> dict:
        return {"separator": self.name, "model": self.model}

    def separate(self, song: Path, out_dir: Path) -> Stems:
        from audio_separator.separator import Separator as AS
        import soundfile as sf

        out_dir = Path(out_dir)
        out_dir.mkdir(parents=True, exist_ok=True)
        sep = AS(output_dir=str(out_dir), output_format="WAV")
        sep.load_model(model_filename=self.model)
        files = [out_dir / Path(f).name for f in sep.separate(str(song))]
        drums = [f for f in files if "(Drums)" in f.name]
        others = [f for f in files if "(Drums)" not in f.name]
        if len(drums) != 1 or not others:
            raise RuntimeError(f"unexpected Demucs output: {[f.name for f in files]}")
        backing = out_dir / f"{Path(song).stem}_backing.wav"
        mix_stems(others, backing)
        final_drums = out_dir / f"{Path(song).stem}_drums.wav"
        drums[0].replace(final_drums)
        for f in others:
            f.unlink()
        return Stems(drums=final_drums, backing=backing)


def mix_stems(paths, out: Path) -> None:
    """Sum audio files of equal length and sample rate (the drumless track)."""
    import soundfile as sf

    total, sr = None, None
    for p in paths:
        y, r = sf.read(str(p), always_2d=True)
        if sr is None:
            total, sr = y.astype(np.float64), r
        else:
            if r != sr or y.shape != total.shape:
                raise ValueError(f"stem {p} does not match the others")
            total += y
    peak = np.abs(total).max()
    if peak > 1.0:  # avoid clipping; stems from Demucs can sum above 0 dBFS
        total /= peak
    sf.write(str(out), total, sr, subtype="PCM_16")


SEPARATORS = {"none": PassthroughSeparator, "demucs": DemucsSeparator}
