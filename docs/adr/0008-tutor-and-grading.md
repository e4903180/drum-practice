# ADR-0008: Rule-based tutor in core, Claude only words it

Status: accepted (2026-12-30)

## Context
Feature 2 needs a practice history, weak spots, difficulty levels and a next step. It must work without an API key and without the server, and give both apps the same answer.

## Decision
- **Rules live in core** and are tested there: `PassTracker`, `PracticeLog`, `DifficultyGrader`, `Tutor`. `TutorText` holds the Traditional Chinese wording, so Android and iOS say the same thing.
- **Passes** are cut by `PassTracker`. It scores a loop pass shortly after the wrap, so an early first note or a late last note counts for the right pass. Only the played part is scored. A seek or speed change starts a new pass.
- **History** is `songs/<id>/practice.jsonl` on the phone, one pass per line, stored note by note so the analysis can be improved and rerun. Passes under 8 notes are not kept.
- **Weak spots** come from the last 5 passes of the same input type:

| Finding | Rule |
|---|---|
| Overall early/late | mean ≥ 20 ms and > 3 standard errors |
| One drum early/late | ≥ 12 ms from the other drums and > 3 standard errors, at least 8 hits on both sides |
| One drum missed | ≥ 20% missed, at least 8 notes |
| Bars missed | ≥ 25% missed and 10 points above the average, at least 4 notes |
| Bars unsteady | spread ≥ 35 ms and 1.3 × the average |
| Unsteady overall | spread ≥ 35 ms |
| Extra hits | ≥ 15% of the expected notes |

  With steady simulated playing (±25 ms at random, 8 bars), chance alone gives a finding in 0.6% of passes.
  Drums are compared with each other, not with the click, so a wrong latency setting can't look like a slow foot. With a mic, per-drum findings use only notes that stand alone, because one onset covers a whole chord.
- **Difficulty** is a 0..100 score: hand rate 30, kick rate 25, syncopation of kick and snare 25, pattern changes 10, kit pieces 10. Rates are the 90th percentile over bars, so one fill doesn't decide the level. Levels start at 0/20/35/55/75. It can be graded at any speed and for any bars.
- **Next step**: below 85% hits slow down by 10% (below 70%: 15%), otherwise loop weak bars, and after two clean passes in a row (≥ 95%, spread ≤ 30 ms) speed up by 5%.
- **Claude is optional and on the server** (`POST /feedback`, `feedback.py`). It gets the report (numbers only: no title, no audio), may not add problems or change the next step, and is asked only when the user taps. Key in the server's environment, 50 requests a day by default. The default model is `claude-opus-5-6` (`DRUM_AI_MODEL` changes it) at low effort, with server-side refusal fallback.

## Options considered
- Let Claude analyse the raw hits: costs money on every pass, needs a connection, can't be unit tested, and may invent problems.
- Key in the app: anyone with the APK could read it.
- A learned difficulty model: no labelled charts to train on.

## Consequences
- The weak-spot thresholds are reasoned from synthetic playing and have **not** been checked against real practice yet. Do that once there is a kit.
- The levels were run on the 23 MDB Drums tracks (`docs/bench/2026-12-30-difficulty-levels.md`): with human annotations all are within one level of a guess made from the style, rank correlation 0.81. There are no real labels, so the limits were left as they are.
- Transcription errors move the level by one on about half the tracks (13 of 23, one moved by more), mostly towards the middle. The app says so, and correcting the chart updates it.
- `pipeline/tests/data/tutor_report.json` is read by the core and the server tests, so the two can't drift apart.
