"""Drum event types shared by every pipeline stage.

Instrument classes follow MDB Drums: KD kick, SD snare, HH hi-hat, TT toms,
CY cymbals (crash/ride), OT other percussion.
"""
from __future__ import annotations

from dataclasses import dataclass, asdict

INSTRUMENTS = ("KD", "SD", "HH", "TT", "CY", "OT")

# One representative General MIDI drum note per class (used when writing MIDI).
GM_NOTE = {"KD": 36, "SD": 38, "HH": 42, "TT": 45, "CY": 49, "OT": 56}

_GM_TO_CLASS = {}
for _n in (35, 36):
    _GM_TO_CLASS[_n] = "KD"
for _n in (37, 38, 39, 40):
    _GM_TO_CLASS[_n] = "SD"
for _n in (22, 26, 42, 44, 46):  # 22/26: hi-hat edge on Roland kits
    _GM_TO_CLASS[_n] = "HH"
for _n in (41, 43, 45, 47, 48, 50, 58):  # 58: low tom rim on Roland kits
    _GM_TO_CLASS[_n] = "TT"
for _n in (49, 51, 52, 53, 55, 57, 59):
    _GM_TO_CLASS[_n] = "CY"


def gm_note_to_class(note: int) -> str:
    """Map any General MIDI percussion note to one of INSTRUMENTS."""
    return _GM_TO_CLASS.get(note, "OT")


@dataclass(frozen=True)
class DrumEvent:
    time: float  # seconds from the start of the song
    instrument: str  # one of INSTRUMENTS
    velocity: int = 100  # 1..127

    def __post_init__(self):
        if self.instrument not in INSTRUMENTS:
            raise ValueError(f"unknown instrument {self.instrument!r}")
        if self.time < 0:
            raise ValueError("time must be >= 0")
        if not 1 <= self.velocity <= 127:
            raise ValueError("velocity must be 1..127")

    def to_dict(self) -> dict:
        return asdict(self)


def sort_events(events) -> list[DrumEvent]:
    return sorted(events, key=lambda e: (e.time, INSTRUMENTS.index(e.instrument)))
