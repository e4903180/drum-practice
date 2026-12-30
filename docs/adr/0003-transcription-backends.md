# ADR-0003: Pluggable transcribers, librosa baseline as the floor

Status: accepted (2026-12-02). The omnizart part is superseded by ADR-0010.

## Context
omnizart (MIT) is the planned drum transcriber, but it pins Python <= 3.8 and an old TensorFlow, and can't run in the cloud session. We need something that runs everywhere, so the whole flow and the bench work today.

## Decision
`Transcriber` interface with:
- `baseline`: band-split onset detection (librosa). Covers KD/SD/HH only. Default for now.
- `omnizart`: runs in its own Docker image (`pipeline/docker/omnizart`) on the GPU PC.
Any new model must beat the baseline on the bench under the "worse" rule (CLAUDE.md) before it becomes the default.

## Results (MDB Drums, 23 real tracks, ±50 ms)
Thresholds were tuned on the same 23 tracks (3 numbers), so these scores are slightly optimistic.

| run | KD | SD | HH |
|---|---|---|---|
| drum stem, v1 thresholds (0.10/0.10/0.07) | 0.369 | 0.567 | 0.717 |
| drum stem, v2 thresholds (0.30/0.30/0.10) | 0.765 | 0.572 | 0.725 |
| full mix, no separation, v2 | 0.428 | 0.314 | 0.643 |

The drop from drum stem to full mix shows why separation comes before transcription.

## Consequences
TT and CY are 0 with the baseline, so manual chart editing is required (see requirements). Next: Demucs and omnizart runs on the GPU PC.
