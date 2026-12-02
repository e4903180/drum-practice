# ADR-0004: Chart JSON v1 as the pipeline ↔ app interchange format

Status: accepted (2026-12-02)

## Decision
The pipeline writes `chart.json` (schema in `pipeline/drumpipe/chart.py`): a tempo map as beat times, plus events with both the real onset `time` and a quantised `beat` (16th grid by default). The grid is extended backwards so no event has a negative beat. The core parses it, edits it, and renders alphaTex. MIDI is also written for use in other tools.

## Why both time and beat
`beat` drives notation and loops. `time` keeps the real performance for feature 2 comparisons and for re-quantising later (e.g. triplets) without rerunning models.

## Consequences
Schema changes bump `version`. The core must reject versions it doesn't know.
