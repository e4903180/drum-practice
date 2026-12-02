# ADR-0002: Heavy processing runs as a job server on tony's Windows GPU PC

Status: accepted (2026-12-02)

## Context
Separation (Demucs) and model-based transcription want a GPU. The cloud dev session has no GPU, no Docker daemon, and cannot download Demucs weights or the Android SDK.

## Decision
`pipeline/` is a Python package with a small FastAPI job server (`drumpipe.server`). It runs on tony's GPU PC and is reached by the app over the LAN, or over a tunnel later. Long runs and APK builds are dispatched with Remote Control. The app only uploads a song and downloads chart/backing/drums/MIDI.

## Options considered
- Cloud GPU per job (Modal, RunPod): no home PC needed. Costs money per run and needs uploads of copyrighted songs. Revisit when other people use the app.
- On-device separation: too slow and too large for phones today.

## Consequences
The PC must be on to process new songs. Already-processed songs are cached on the phone. Optional `DRUM_TOKEN` bearer auth.
