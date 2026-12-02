# drum-practice: rules for Claude

## Project
A drum practice tool. Feature 1: song → drum chart + drumless backing track (speed change, A-B loop, manual correction). Feature 2: AI drum tutor (hit comparison, video playback, feedback). Feature 1 comes first.

Layout:
- `pipeline/`: Python backend (separate drums → transcribe → chart). Heavy models run on tony's Windows GPU PC.
- `bench/`: desktop measurement tool. It uses the same defaults as the app/pipeline.
- `core/`: Kotlin Multiplatform shared core (chart model, timing, loop, hit compare). No UI code.
- `app-android/` (Compose), `app-ios/` (SwiftUI, XcodeGen; built on tony's Mac).
- `docs/`: requirements, ADRs (`docs/adr/NNNN-*.md`, numbers only go up), roadmap, devlog, benchmark reports.

## Working rules
- One topic per thread. Threads notify each other when they depend on each other.
- Auto-merge when CI is green, using **merge commits** (no squash).
- Write every non-trivial decision as an ADR: context, decision, options considered, consequences. Mark superseded ADRs.
- Measure before changing: run the bench on fixed real test data and compare before and after. "Worse" means any of KD/SD/HH F-measure drops by more than 1 point (mean over tracks). If anything gets worse, don't adopt the change, even when another metric improves.
- Synthetic audio is only for quick checks. Decisions rest on real recordings.
- Every bench report starts with a `Config:` line and says whether it matches the app defaults.
- Long runs write one JSONL line per track, can resume, and keep the raw outputs (MIDI/JSON), not just scores.
- Never commit audio, model weights, keys, passwords or personal data. Test audio lives outside the repo (`DRUM_DATA` env var).
- Ask tony before: any public release, making the repo public, deleting files outside the repo, anything sent outside the project, scheduling reboots on his machines.
- Test on a real phone in the first usable version of anything that touches audio latency, MIDI or the mic.
- Android signing key: created on tony's PC, backed up twice, never in the repo or the cloud.
