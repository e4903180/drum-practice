# Devlog

## 2026-12-02
- Repo set up: CLAUDE.md rules, docs (requirements, roadmap, ADR 0001-0004), pipeline CI.
- Pipeline: separate (Demucs via audio-separator, untested here) → transcribe (librosa baseline; omnizart in Docker, untested here) → chart JSON + MIDI. FastAPI job server.
- Bench on MDB Drums (real recordings, outside repo). Baseline v2 on drum stems: KD 0.765, SD 0.572, HH 0.725. Full mix without separation: 0.428/0.314/0.643.
- Blocked in the cloud session: Demucs weights, Docker, Android SDK, Kotlin/Native. These run on tony's PC/Mac.
- KMP core (PR #2): chart, tempo map, practice loop, editor, alphaTex. 16 JVM tests. alphaTex output parsed by alphaTab 1.6.3 in Node on a real chart.
- PRs #1-#3 merged (pipeline, core, Android). CI builds the debug APK.
- iOS app on branch `ios-app` (draft PR #4), waiting for the Mac build.
- Feature 2 groundwork: hit input layer + scoring in core, MIDI and mic inputs on Android, "評分" mode per loop pass. Mic onset F 0.929 on MDB drum stems.

## 2026-12-30
- Tutor (ADR-0008): practice history per song, weak spots, five difficulty levels and a next step, all rules in core. Android "家教" sheet with an apply button; levels in the library.
- Scoring fix: hits around a loop wrap now count for the right pass, and starting or stopping mid-loop no longer reports the unplayed bars as missed.
- Optional `POST /feedback`: Claude words the report. Tested against a fake API only, no key yet.
- Manual chart correction (ADR-0007): select/brush tools, move and change drum, autosave, kept original, drum stem playback while editing. Fixed: edits were lost on the system back gesture. Tap and highlight checked in headless Chromium on all 320 steps of a 20-bar chart; not yet on a phone.
- Difficulty levels run on MDB Drums: the order makes sense (rank correlation 0.81 with style guesses). Baseline transcription moves the level by one on about half the tracks.
- Practice video and synced replay (Android): records camera, mic sound, hits and song position on one clock. The replay shows the video, the chart with 早/晚/✕/多 marks and a scrolling hit lane, per loop pass. Judging and timing live in core (`Take`, `TakeReview`, `FollowSync`), so iOS can reuse them.
- New emulator workflow records and replays a take with the virtual camera and uploads screenshots. It can't check real camera, mic or headphone delay.
- Toms and cymbals (ADR-0010): own CRNN trained on E-GMD (CC BY 4.0). On MDB drum stems KD 0.963, SD 0.886, HH 0.745 (0.653 with another seed, so keep the baseline hi-hat), TT 0.411, CY 0.530 (baseline 0.765/0.572/0.725/0/0). Not the default yet: needs the Demucs check on the GPU PC. omnizart measured: worse hi-hat, dropped.
- The bench report now also shows pooled F and false hits, so invented toms in songs without toms are visible.
