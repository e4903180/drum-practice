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
- Practice video and synced replay (Android): records camera, mic sound, hits and song position on one clock. The replay shows the video, the chart with 早/晚/✕/多 marks and a scrolling hit lane, per loop pass. Judging and timing live in core (`Take`, `TakeReview`, `FollowSync`), so iOS can reuse them.
- New emulator workflow records and replays a take with the virtual camera and uploads screenshots. It can't check real camera, mic or headphone delay.
