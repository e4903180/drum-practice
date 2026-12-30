# ADR-0007: Practice video and synced replay

Status: accepted (2026-12-30)

## Context
The player should be able to watch a take and see which notes were early, late or missed. Four things must line up: video, sound, hits and song position. The song position jumps (A-B loop, pause, seek) and runs at a practice speed. The onset detector already uses the mic.

## Decision
- **One axis.** Everything is stamped with the monotonic clock as "take seconds" (0 = record pressed). `Take` JSON v1 stores the raw hits, a snapshot of the chart, the latency setting and the timeline.
- **Timeline from position samples.** `TakeTimelineBuilder` gets the player position about 60 times a second and fits segments (median offset). A lasting jump of more than 30 ms starts a new segment. A new pass starts only when the song position is not continuous.
- **Judging per segment, in core.** `TakeReview` reuses `HitMatcher`. Hits close to a loop wrap are offered to both sides, so an early first beat counts for the pass it belongs to. Notes in the last 100 ms before a stop are not judged. Early/late = more than 25 ms off (outside "perfect").
- **Latency** is applied when reviewing, to the song and not to the media: the replay shows the song where the player heard it.
- **Video without sound from CameraX, sound from our own mic stream.** The WAV is cut on save to start 0.5 s before the video. ExoPlayer plays both as one merged source.
- **Video start** is estimated as the smallest (now − recorded duration) over CameraX status events. What remains is the phone's encoder delay, so the replay has a manual correction (±300 ms), stored per phone.
- **Backing track** is a second player that follows the video: rate changes of up to 8 % for small drift, a seek above 250 ms (`FollowSync`).
- **Storage**: `noBackupFilesDir/takes/<song>/<take>/`. Videos stay on the phone and out of Android's cloud backup.

## Options considered
- CameraX records the sound: two mic users in one app, and no exact sample times. Rejected.
- Own MediaCodec/MediaMuxer pipeline: exact frame times, but much more code to get right across phones. Revisit if the correction differs from take to take.
- Mixing the backing track into the video file: no volume control, and no slow motion with separate levels. Rejected.

## Consequences
- An old take keeps its old chart when the chart is edited later.
- The 30 fps video can't show timing better than about 33 ms. The marks come from the hits, not from the picture.
- Still to check on a real phone: video/sound offset and whether it is stable, mic level next to a kit, Bluetooth headphone delay, heat and storage on long takes.
