# ADR-0006: One hit-input layer (MIDI + mic) and scoring in core

Status: accepted (2026-12-02)

## Context
tony has no kit yet, so both e-drums and acoustic drums must work. Feature 2 starts with comparing played hits against the chart.

## Decision
- Core: `Hit` (song time, instrument or null, source), `MidiDrumMap` (GM plus common e-drum edge/rim notes), `HitMatcher` (windows in real ms that scale with playback speed: perfect ≤25, good ≤50, ok ≤100; a mic onset can cover every note of a chord), `PracticeReport` (accuracy, mean offset = rushing/dragging, spread, per-instrument), `LatencyCalibrator` (median tap offset), and `OnsetDetector` (streaming log spectral flux, pure Kotlin).
- Platforms only produce raw hits with a monotonic timestamp. Android: `MidiHitInput` (android.media.midi, first device) and `MicHitInput` (AudioRecord UNPROCESSED, float). The practice screen maps them to song time with the player position, speed and a latency setting, then scores each loop pass.

## Bench (MDB Drums drum stems, all drums merged, ±50 ms)
| ratio / delta | onset F |
|---|---|
| 1.5 / 0.10 | 0.891 |
| 1.2 / 0.10 | 0.913 |
| 1.5 / 0.05 | 0.915 |
| **1.2 / 0.05** (adopted) | 0.933 |
| 1.2 / 0.05 + warm-up (final) | 0.929 |

Warm-up (no detections until 20 frames of history) removes a false onset at the start of every stream, which the synthetic test caught. It costs 0.4 points on the bench, inside the 1-point "worse" rule. The parameters were tuned on the same tracks, and a phone mic in a room is not a clean stem, so a real-device check is required before trusting the mic path.

## Options considered
- Per-drum classification from the mic: not reliable enough yet (see ADR-0003 TT/CY). Mic scoring is timing-only for now.
- Platform onset detectors (aubio, iOS AVAudio): would split behaviour between platforms.

## Consequences
The mic hears the backing track unless the user wears headphones, which the app should tell them. Latency must be calibrated per device (calibration UI still to build).

## Update 2026-12-30: mic time follows the audio clock
Mic hits were timed from one clock reading at the start of a session. The audio chip and the system clock drift apart (50 ppm is 60 ms after 20 minutes), and one slow first read shifted the whole session. `SampleClock` in core now uses the capture timestamps of `AudioRecord`, or the earliest read of the last 5 seconds on devices without them. Hits may land slightly earlier than before, so a latency value set by hand should be checked again on the real phone.
