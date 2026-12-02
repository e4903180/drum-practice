# drum-practice

A drum practice tool. Turn a song into a drum chart plus a drumless backing track, then practice along with speed control and section loops. An AI drum tutor comes later.

- `pipeline/`: separation + transcription + chart (Python), with a job server for the app
- `bench/`: accuracy measurement on MDB Drums
- `core/`: Kotlin Multiplatform shared logic
- `docs/`: requirements, roadmap, ADRs, devlog, bench reports

See `docs/setup-windows.md` to run the pipeline on a GPU PC.

Third-party: python-audio-separator (MIT), Demucs (MIT), omnizart (MIT), librosa (ISC), alphaTab (MPL-2.0, unmodified). Test data: MDB Drums (CC BY-NC-SA 4.0, not redistributed).
