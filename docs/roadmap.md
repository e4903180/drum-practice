# Roadmap

## Feature 1: song → drum chart + drumless backing
1. [x] Repo, docs, CI, collaboration rules
2. [ ] Pipeline: separate (Demucs via python-audio-separator) → transcribe → chart (MIDI + chart JSON)
   - [x] Baseline transcriber (librosa, runs anywhere) + chart export
   - [x] CRNN transcriber with toms and cymbals (ADR-0010); omnizart measured and dropped
   - [ ] Check the CRNN on Demucs stems (`training/run_gpu.ps1`), then make it the default
   - [ ] Demucs separation on tony's GPU
3. [x] Bench tool on MDB Drums (real recordings, CC BY-NC-SA, outside the repo)
4. [x] KMP shared core: chart model, tempo map, loop/speed math, chart editing
5. [x] Android app MVP: chart view (alphaTab in WebView), synced backing, speed without pitch change, A-B loop, edit notes
   - [x] Manual correction: select, add, delete, move, change drum, undo, autosave, back to the original (ADR-0007). iOS UI still to do
6. [ ] iOS app (SwiftUI + core xcframework, built on Mac)
7. [ ] App ↔ pipeline server (upload, job status, download)
8. [ ] First install on a real phone; signing key; GitHub Releases (ask before publishing)

## Feature 2: AI drum tutor
1. [x] Hit input layer: MIDI (USB e-drum) + mic onset detection, one interface
2. [ ] Hit comparison vs chart; latency calibration on a real device
3. [ ] Video recording + synced playback
   - [x] Android + shared core, tested on an emulator (ADR-0009)
   - [ ] Check on a real phone: video/sound offset, mic level, headphones
   - [ ] iOS
4. [ ] AI feedback, chart difficulty levels, practice suggestions
   - [x] Practice history, weak spots, levels, next step (rules in core, Android sheet)
   - [x] Optional written feedback by Claude on the server (tested with fake answers only)
   - [x] Levels checked on the 23 MDB Drums tracks
   - [ ] Check weak-spot thresholds on real practice; try with a real API key; iOS sheet
5. [ ] Online lessons (last)
