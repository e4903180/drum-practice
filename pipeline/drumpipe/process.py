"""End-to-end: song -> stems -> events -> chart. Used by the CLI, server and bench."""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from .chart import build_chart, estimate_beats, write_chart_json, write_midi
from .separate import SEPARATORS
from .transcribe import TRANSCRIBERS

# App defaults. The bench reads these too, so reports measure what users get.
DEFAULTS = {"separator": "demucs", "transcriber": "baseline", "subdivision": 4}


def process_song(song: Path, out_dir: Path, separator: str = DEFAULTS["separator"],
                 transcriber: str = DEFAULTS["transcriber"],
                 subdivision: int = DEFAULTS["subdivision"],
                 title: str | None = None) -> dict:
    song, out_dir = Path(song), Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    sep = SEPARATORS[separator]()
    tr = TRANSCRIBERS[transcriber]()
    stems = sep.separate(song, out_dir)
    events = tr.transcribe(stems.drums)
    beats = estimate_beats(song)  # beats from the full mix are steadier
    chart = build_chart(events, beats, title=song.stem if title is None else title, subdivision=subdivision)
    chart["config"] = {**sep.config(), **tr.config()}
    write_chart_json(chart, out_dir / "chart.json")
    write_midi(events, out_dir / "drums.mid", bpm=chart["tempoBpm"] or 120.0)
    return {
        "chart": str(out_dir / "chart.json"),
        "midi": str(out_dir / "drums.mid"),
        "drums": str(stems.drums),
        "backing": str(stems.backing) if stems.backing else None,
    }


def main(argv=None):
    p = argparse.ArgumentParser(description="Song -> drum chart + drumless backing")
    p.add_argument("song", type=Path)
    p.add_argument("-o", "--out", type=Path, required=True)
    p.add_argument("--separator", choices=sorted(SEPARATORS), default=DEFAULTS["separator"])
    p.add_argument("--transcriber", choices=sorted(TRANSCRIBERS), default=DEFAULTS["transcriber"])
    a = p.parse_args(argv)
    print(json.dumps(process_song(a.song, a.out, a.separator, a.transcriber), indent=1))


if __name__ == "__main__":
    main()
