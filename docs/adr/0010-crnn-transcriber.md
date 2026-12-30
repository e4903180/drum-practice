# ADR-0010: Our own CRNN for toms and cymbals

Status: accepted as an option (2026-12-30). It becomes the app default only after the Demucs check below.

## Context
The baseline (ADR-0003) can't detect toms or cymbals. omnizart was the planned next step. Its drum weights do download in the cloud session (GitHub release), so it could be measured there. Demucs weights still can't be downloaded there.

## Decision
- Train a small CRNN (163k parameters, `training/`) on E-GMD: human performances on an e-kit, 43 kits, CC BY 4.0. We used 6 random kits per performance, 48 hours, 30 minutes of CPU training.
- MDB Drums is never trained on. It is used to measure and to pick the five thresholds.
- Two transcribers: `crnn`, and `crnn-hh-baseline`, which keeps the baseline's hi-hat and so can't make it worse. `crnn-hh-baseline` is the first candidate for the default (reason under "What these numbers don't show").
- Its scores are those of CRNN v1 with the baseline's hi-hat: 0.963 / 0.886 / 0.725 / 0.411 / 0.530 on drum stems.
- Weights stay out of the repo (CLAUDE.md). They live in the models folder, see `training/README.md`.
- Drop omnizart as a candidate.

## Results
MDB Drums, 23 real tracks, ±50 ms, mean F over tracks. Drum stem = the original stem, no separation.

| drum stem | KD | SD | HH | TT | CY |
|---|---|---|---|---|---|
| baseline | 0.765 | 0.572 | 0.725 | 0 | 0 |
| omnizart, its own thresholds (TT/CY: 0.85 z-score, not official) | 0.888 | 0.763 | 0.668 | 0.164 | 0.259 |
| **CRNN v1, shipped thresholds** | **0.963** | **0.886** | **0.745** | **0.411** | **0.530** |
| CRNN v1, thresholds left-one-song-out | 0.959 | 0.886 | 0.745 | 0.411 | 0.522 |
| v1 recipe, second seed, left-one-song-out | 0.937 | 0.830 | 0.653 | 0.445 | 0.446 |
| v2: v1 + backing music + treble cut, left-one-song-out | 0.912 | 0.849 | 0.637 | 0.495 | 0.415 |
| v3: v1 + backing music, left-one-song-out | 0.938 | 0.808 | 0.611 | 0.452 | 0.358 |

| full mix, no separation | KD | SD | HH | TT | CY |
|---|---|---|---|---|---|
| baseline | 0.428 | 0.314 | 0.643 | 0 | 0 |
| CRNN v1, shipped thresholds | 0.749 | 0.600 | 0.602 | 0.236 | 0.320 |

- Counting all hits together on drum stems, false hi-hats fall from 1990 to 443 and pooled hi-hat F rises from 0.692 to 0.854.
- Toms: 32 of 90 found, 7 false. The threshold is high on purpose: an invented tom is worse to correct than a missing one. Only 7 tracks contain toms, so the tom score is rough.
- v2, v3 and omnizart break the "worse" rule on the hi-hat, so they are not adopted.

## What these numbers don't show
- v1 was picked among three recipes by its MDB score, so its lead is optimistic. Retraining the same recipe with another seed gave a hi-hat of 0.653, below the baseline. The hi-hat gain is therefore luck of the draw, not a property of the method. Kick, snare, toms and cymbals beat the baseline in all four trainings.
- On the full mix the CRNN's hi-hat is worse than the baseline. Demucs stems lie between a clean stem and a mix, and the app uses Demucs stems. That is why the default does not change yet.

## Next
Run `training/run_gpu.ps1` on the GPU PC. It scores baseline, `crnn` and `crnn-hh-baseline` on Demucs stems. Make the best one that passes the "worse" rule the default. `-Train` also trains a larger version.

## Options considered
- omnizart: writes only KD/SD/HH by default. Its raw 13-class output does cover toms and cymbals, but weakly.
- ADTOF (public five-class model, CC BY-NC-SA 4.0): not run. It would be a useful reference, but its licence rules out commercial use.
- Training on MDB Drums with song-wise splits: the weights would inherit its NonCommercial licence, and it would leave no independent test set.
