"""Turn drum events into a chart: beat grid, quantised positions, exports.

The chart JSON (schema v1) is the interchange format between the pipeline and
the Kotlin core (see docs/adr/0004-chart-format.md):

{
  "version": 1,
  "title": "...",
  "timeSignature": [4, 4],
  "tempoBpm": 120.0,             # median tempo, for display
  "beats": [0.51, 1.02, ...],   # seconds of each beat (tempo map)
  "subdivision": 4,              # grid steps per beat (4 = 16th notes)
  "events": [
    {"time": 0.51, "beat": 0.0, "instrument": "KD", "velocity": 100}
  ]
}

`beat` is the quantised position in beats from beats[0]. `time` keeps the
real onset so practice feedback can compare against the actual recording.
"""
from __future__ import annotations

import json
from pathlib import Path

import numpy as np

from .events import DrumEvent, GM_NOTE, sort_events

SCHEMA_VERSION = 1
FALLBACK_BPM = 120.0  # grid for songs where no beat is found


def estimate_beats(audio: Path, sr: int = 22050) -> np.ndarray:
    import librosa

    y, sr = librosa.load(str(audio), sr=sr, mono=True)
    _, beats = librosa.beat.beat_track(y=y, sr=sr, units="time")
    return np.asarray(beats, dtype=float)


def time_to_beat(times, beats: np.ndarray) -> np.ndarray:
    """Fractional beat index for each time, extrapolating at both ends."""
    times = np.asarray(times, dtype=float)
    if len(beats) < 2:
        raise ValueError("need at least two beats")
    idx = np.arange(len(beats), dtype=float)
    out = np.interp(times, beats, idx)
    first_period = beats[1] - beats[0]
    last_period = beats[-1] - beats[-2]
    before = times < beats[0]
    after = times > beats[-1]
    out[before] = (times[before] - beats[0]) / first_period
    out[after] = len(beats) - 1 + (times[after] - beats[-1]) / last_period
    return out


def extend_beats_to_zero(beats: np.ndarray) -> np.ndarray:
    """Prepend beats (at the first beat period) so the grid starts at or before 0 s.

    Beat trackers often start on the first strong beat. Hits before it would
    otherwise get negative beat positions.
    """
    if len(beats) < 2:
        return beats
    period = beats[1] - beats[0]
    n = int(np.ceil(max(0.0, beats[0]) / period - 1e-9))
    pre = beats[0] - period * np.arange(n, 0, -1)
    return np.concatenate([pre, beats])


def build_chart(events: list[DrumEvent], beats: np.ndarray, title: str = "",
                subdivision: int = 4, time_signature=(4, 4)) -> dict:
    events = sort_events(events)
    beats = np.asarray(beats, dtype=float)
    if len(beats) < 2:  # silent or very short song; the app needs at least two beats
        start = beats[0] if len(beats) else 0.0
        beats = start + np.arange(2) * 60.0 / FALLBACK_BPM
    beats = extend_beats_to_zero(beats)
    pos = time_to_beat([e.time for e in events], beats) if events else np.array([])
    q = np.round(pos * subdivision) / subdivision
    seen = set()
    out = []
    for e, b in zip(events, q):
        key = (float(b), e.instrument)
        if key in seen:  # two hits of one drum on the same grid step -> keep first
            continue
        seen.add(key)
        out.append({"time": round(e.time, 4), "beat": float(b),
                    "instrument": e.instrument, "velocity": e.velocity})
    periods = np.diff(beats)
    tempo = float(60.0 / np.median(periods)) if len(periods) else 0.0
    return {
        "version": SCHEMA_VERSION,
        "title": title,
        "timeSignature": list(time_signature),
        "tempoBpm": round(tempo, 2),
        "beats": [round(float(b), 4) for b in beats],
        "subdivision": subdivision,
        "events": out,
    }


def write_chart_json(chart: dict, path: Path) -> None:
    # Explicit UTF-8: the default on Windows is the local code page, which the
    # app can't read and which can't hold every title.
    Path(path).write_text(json.dumps(chart, ensure_ascii=False, indent=1), encoding="utf-8")


def write_midi(events: list[DrumEvent], path: Path, bpm: float = 120.0,
               ticks_per_beat: int = 480) -> None:
    """Write events on MIDI channel 10 at their real times."""
    import mido

    mid = mido.MidiFile(ticks_per_beat=ticks_per_beat)
    track = mido.MidiTrack()
    mid.tracks.append(track)
    tempo = mido.bpm2tempo(bpm)
    track.append(mido.MetaMessage("set_tempo", tempo=tempo, time=0))
    msgs = []
    for e in sort_events(events):
        tick = int(round(mido.second2tick(e.time, ticks_per_beat, tempo)))
        note = GM_NOTE[e.instrument]
        msgs.append((tick, 1, mido.Message("note_on", channel=9, note=note, velocity=e.velocity)))
        msgs.append((tick + ticks_per_beat // 8, 0, mido.Message("note_off", channel=9, note=note, velocity=0)))
    msgs.sort(key=lambda m: (m[0], m[1]))
    last = 0
    for tick, _, msg in msgs:
        track.append(msg.copy(time=tick - last))
        last = tick
    mid.save(str(path))
