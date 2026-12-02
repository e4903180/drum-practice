# Requirements

- Mobile app (Android + iOS). tony has no drum kit yet, so the app must work with both an e-drum (USB/MIDI) and an acoustic kit (mic).
- Input: any song file the user owns. Output: drum chart, drumless backing track, drum-only stem.
- Playback: speed change without pitch change, A-B section loop, chart synced with audio.
- Transcription is weak on toms and cymbals, so the chart must be editable by hand.
- Heavy processing (separation, transcription) runs on a server: tony's Windows GPU PC first, cloud GPU later.
- Avoid AGPL dependencies (e.g. Stemdeck). alphaTab (MPL-2.0) is used as a library only.
