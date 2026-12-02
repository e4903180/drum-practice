# ADR-0005: What lives in the shared core

Status: accepted (2026-12-02)

## Decision
`core/` (KMP: jvm, plus iosArm64/iosSimulatorArm64 on macOS) holds:
- `Chart`: JSON v1 parse/serialise with a version check
- `TempoMap`: time ↔ beat (same maths as the pipeline)
- `PracticeSession`: speed limits, A-B loop (snapped to bars by default), seek-on-loop-end, alphaTab cursor ticks, count-in clicks
- `ChartEditor`: toggle, reassign, clear range, undo/redo
- `AlphaTex`: chart → alphaTex percussion staff (syntax checked against alphaTab 1.6.3 in Node)

Platforms only play audio and draw UI. They report the player position and do what `PracticeSession` returns.

## Build layout
The root Gradle build contains only `core`, so it builds without the Android SDK (cloud session, cheap CI). `app-android/` is its own Gradle build and pulls in core with `includeBuild("..")`.

## Consequences
Hit comparison for feature 2 goes into core too, from its first commit.
