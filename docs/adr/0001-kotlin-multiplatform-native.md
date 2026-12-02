# ADR-0001: Kotlin Multiplatform native app, alphaTab in a WebView

Status: accepted (2026-11-29, tony)

## Context
Mobile app for Android and iOS. Feature 2 (hit comparison) is latency-sensitive. tony shipped a previous app with a KMP shared core, CI and a signing flow.

## Decision
A KMP shared core (`core/`) holds all non-UI logic. Android uses Compose and iOS uses SwiftUI. The drum chart is rendered by alphaTab (MPL-2.0, used unmodified as a library) inside a WebView, fed alphaTex that the core generates.

## Options considered
- Capacitor (web app in a native shell): fastest route to feature 1 because alphaTab and Tone.js are native to it. Rejected because audio/MIDI latency is harder to control, and the CI/release flow would have to be rebuilt.
- Web prototype first, decide later: likely means rewriting the UI.

## Consequences
- Speed change without pitch change needs native audio (Android: Media3 ExoPlayer `PlaybackParameters` pitch=1; iOS: `AVAudioUnitTimePitch`).
- Chart rendering depends on a WebView bridge (core → alphaTex → JS).
