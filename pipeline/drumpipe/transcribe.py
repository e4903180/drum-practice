"""Drum transcription backends: drum stem audio -> list of DrumEvent.

- BaselineTranscriber: band-split onset detection with librosa. Needs no
  model weights, so it runs anywhere (CI, cloud). It is the floor every model
  has to beat in the bench.
- CrnnTranscriber: our own small network (training/), all five classes. Runs on
  CPU with onnxruntime; the weights file is not in the repo.
- OmnizartTranscriber: runs omnizart's drum model inside its Docker image
  (omnizart needs Python <= 3.8 and an old TensorFlow). Runs on the GPU PC.
"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import tempfile
from dataclasses import dataclass, field, asdict
from pathlib import Path

import numpy as np

from .events import DrumEvent, gm_note_to_class, sort_events


class Transcriber:
    name = "base"

    def config(self) -> dict:
        return {"transcriber": self.name}

    def transcribe(self, drum_audio: Path) -> list[DrumEvent]:
        raise NotImplementedError


@dataclass
class BaselineConfig:
    sr: int = 44100
    hop: int = 256
    # (low_hz, high_hz, delta) per class. delta is librosa's peak-pick threshold
    # on the normalised band onset envelope.
    bands: dict = field(default_factory=lambda: {
        "KD": (30.0, 120.0, 0.30),
        "SD": (180.0, 2500.0, 0.30),
        "HH": (7000.0, 16000.0, 0.10),
    })
    wait_s: float = 0.05  # minimum gap between two hits of the same class


class BaselineTranscriber(Transcriber):
    name = "baseline"

    def __init__(self, cfg: BaselineConfig | None = None):
        self.cfg = cfg or BaselineConfig()

    def config(self) -> dict:
        return {"transcriber": self.name, **asdict(self.cfg)}

    def transcribe(self, drum_audio: Path) -> list[DrumEvent]:
        import librosa

        y, sr = librosa.load(str(drum_audio), sr=self.cfg.sr, mono=True)
        return self.transcribe_array(y, sr)

    def transcribe_array(self, y: np.ndarray, sr: int) -> list[DrumEvent]:
        import librosa

        cfg = self.cfg
        S = np.abs(librosa.stft(y, n_fft=2048, hop_length=cfg.hop))
        freqs = librosa.fft_frequencies(sr=sr, n_fft=2048)
        wait = max(1, int(round(cfg.wait_s * sr / cfg.hop)))
        events: list[DrumEvent] = []
        for inst, (lo, hi, delta) in cfg.bands.items():
            mask = (freqs >= lo) & (freqs < hi)
            if not mask.any():
                continue
            band = librosa.amplitude_to_db(S[mask], ref=np.max)
            env = librosa.onset.onset_strength(S=band, sr=sr, hop_length=cfg.hop)
            if env.max() <= 0:
                continue
            env = env / env.max()
            peaks = librosa.util.peak_pick(
                env, pre_max=3, post_max=3, pre_avg=10, post_avg=10,
                delta=delta, wait=wait,
            )
            times = librosa.frames_to_time(peaks, sr=sr, hop_length=cfg.hop)
            for f, t in zip(peaks, times):
                vel = int(np.clip(round(30 + 97 * env[f]), 1, 127))
                events.append(DrumEvent(float(t), inst, vel))
        return sort_events(events)


def pick_peaks(p: np.ndarray, threshold: float, gap: int = 4) -> np.ndarray:
    """Frames of local maxima >= threshold; within `gap` frames the higher one wins."""
    peaks = np.where((p[1:-1] >= threshold) & (p[1:-1] >= p[:-2]) & (p[1:-1] > p[2:]))[0] + 1
    out: list[int] = []
    for k in peaks:
        if out and k - out[-1] < gap:
            if p[k] > p[out[-1]]:
                out[-1] = int(k)
        else:
            out.append(int(k))
    return np.array(out, int)


class CrnnTranscriber(Transcriber):
    """Our CRNN (trained on E-GMD, CC BY 4.0; see training/README.md).

    Looks for crnn-egmd.onnx and crnn-egmd.json (thresholds) in the folder named
    by DRUM_MODELS, default ~/.drumpipe/models.
    """

    name = "crnn"
    model = "crnn-egmd"
    classes = ("KD", "SD", "HH", "TT", "CY")  # order of the network outputs
    from_baseline: tuple = ()  # classes the baseline detects instead of the network

    def __init__(self, model_dir: Path | None = None):
        root = Path(model_dir or os.environ.get("DRUM_MODELS") or Path.home() / ".drumpipe" / "models")
        self.path = root / f"{self.model}.onnx"
        if not self.path.is_file():
            raise FileNotFoundError(f"{self.path} not found; see training/README.md for how to get the model")
        self.meta = json.loads(self.path.with_suffix(".json").read_text())
        self._session = None

    def config(self) -> dict:
        return {"transcriber": self.name, "model_file": self.path.name,
                "from_baseline": list(self.from_baseline), **self.meta}

    def probabilities(self, y: np.ndarray) -> np.ndarray:
        """Mono 44.1 kHz audio -> (frames, 5) onset probabilities at 100 fps."""
        import onnxruntime as ort

        from .features import band_magnitudes

        if self._session is None:
            self._session = ort.InferenceSession(str(self.path), providers=["CPUExecutionProvider"])
        return self._session.run(None, {"mag": band_magnitudes(y)[None]})[0][0]

    def transcribe(self, drum_audio: Path) -> list[DrumEvent]:
        import librosa

        from .features import FPS, SR

        y, _ = librosa.load(str(drum_audio), sr=SR, mono=True)
        if len(y) < SR // 10:
            return []
        prob = self.probabilities(y)
        keep = set(self.from_baseline)
        events = [e for e in BaselineTranscriber().transcribe_array(y, SR) if e.instrument in keep] if keep else []
        for i, inst in enumerate(self.classes):
            if inst in keep:
                continue
            for k in pick_peaks(prob[:, i], self.meta["thresholds"][inst]):
                events.append(DrumEvent(k / FPS, inst, int(np.clip(round(127 * prob[k, i]), 1, 127))))
        return sort_events(events)


class CrnnBaselineHihatTranscriber(CrnnTranscriber):
    """The network for everything but the hi-hat, which stays exactly as in the baseline."""

    name = "crnn-hh-baseline"
    from_baseline = ("HH",)


class OmnizartTranscriber(Transcriber):
    """Runs `omnizart drum transcribe` in the drum-practice/omnizart image.

    Build the image once with `docker build -t drum-practice/omnizart
    pipeline/docker/omnizart`. Not runnable in the cloud session (no Docker
    daemon there); it runs on the GPU PC.
    """

    name = "omnizart"
    image = "drum-practice/omnizart"

    def transcribe(self, drum_audio: Path) -> list[DrumEvent]:
        if shutil.which("docker") is None:
            raise RuntimeError("docker not found; omnizart runs inside Docker")
        drum_audio = Path(drum_audio).resolve()
        with tempfile.TemporaryDirectory() as out:
            subprocess.run(
                [
                    "docker", "run", "--rm", "--gpus", "all",
                    "-v", f"{drum_audio.parent}:/in:ro", "-v", f"{out}:/out",
                    self.image, "drum", "transcribe", f"/in/{drum_audio.name}",
                    "-o", "/out",
                ],
                check=True,
            )
            mids = list(Path(out).glob("*.mid"))
            if not mids:
                raise RuntimeError("omnizart produced no MIDI file")
            return events_from_midi(mids[0])


def events_from_midi(path: Path) -> list[DrumEvent]:
    """Read note-on events of any MIDI file as drum events (GM mapping)."""
    import mido

    mid = mido.MidiFile(str(path))
    events = []
    t = 0.0
    for msg in mid:  # iterating a MidiFile yields delta times in seconds
        t += msg.time
        if msg.type == "note_on" and msg.velocity > 0:
            events.append(DrumEvent(t, gm_note_to_class(msg.note), msg.velocity))
    return sort_events(events)


TRANSCRIBERS = {"baseline": BaselineTranscriber, "crnn": CrnnTranscriber,
                "crnn-hh-baseline": CrnnBaselineHihatTranscriber, "omnizart": OmnizartTranscriber}
