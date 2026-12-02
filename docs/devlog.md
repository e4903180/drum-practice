# Devlog

## 2026-12-02
- Repo set up: CLAUDE.md rules, docs (requirements, roadmap, ADR 0001-0004), pipeline CI.
- Pipeline: separate (Demucs via audio-separator, untested here) → transcribe (librosa baseline; omnizart in Docker, untested here) → chart JSON + MIDI. FastAPI job server.
- Bench on MDB Drums (real recordings, outside repo). Baseline v2 on drum stems: KD 0.765, SD 0.572, HH 0.725. Full mix without separation: 0.428/0.314/0.643.
- Blocked in the cloud session: Demucs weights, Docker, Android SDK, Kotlin/Native. These run on tony's PC/Mac.
- KMP core (PR #2): chart, tempo map, practice loop, editor, alphaTex. 16 JVM tests. alphaTex output parsed by alphaTab 1.6.3 in Node on a real chart.
