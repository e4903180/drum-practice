Config: {"from_baseline": ["HH"], "input": "drum_only", "model_file": "crnn-egmd.onnx", "separator": "none", "thresholds": {"CY": 0.6, "HH": 0.5, "KD": 0.75, "SD": 0.7, "TT": 0.85}, "transcriber": "crnn-hh-baseline", "version": "v1", "window": 0.05} (differs from app defaults {"separator": "demucs", "subdivision": 4, "transcriber": "baseline"})

Tracks: 23

Mean = average over tracks that contain the class. Pooled F counts all hits of all tracks together, so false hits in tracks without the class count too.

| Class | mean F | mean P | mean R | tracks | pooled F | hits | found | false |
|---|---|---|---|---|---|---|---|---|
| KD | 0.963 | 0.956 | 0.976 | 23 | 0.965 | 1539 | 1500 | 71 |
| SD | 0.886 | 0.866 | 0.921 | 22 | 0.889 | 2654 | 2397 | 340 |
| HH | 0.725 | 0.646 | 0.927 | 20 | 0.692 | 2639 | 2451 | 1990 |
| TT | 0.411 | 0.690 | 0.312 | 7 | 0.496 | 90 | 32 | 7 |
| CY | 0.530 | 0.561 | 0.666 | 17 | 0.756 | 1002 | 749 | 230 |

| Track | KD | SD | HH | TT | CY | sec |
|---|---|---|---|---|---|---|
| MusicDelta_80sRock | 0.97 | 0.67 | - | - | 0.77 | 1.2 |
| MusicDelta_Beatles | 0.98 | 0.88 | - | 0.71 | - | 0.2 |
| MusicDelta_BebopJazz | 0.69 | 0.78 | 0.51 | - | 0.36 | 0.7 |
| MusicDelta_Britpop | 0.97 | 0.95 | 0.87 | - | 1.00 | 0.2 |
| MusicDelta_CoolJazz | 0.97 | 0.88 | 0.49 | - | 0.29 | 0.7 |
| MusicDelta_Country1 | 1.00 | - | 0.70 | - | - | 0.3 |
| MusicDelta_Disco | 1.00 | 1.00 | 0.89 | - | - | 1.0 |
| MusicDelta_FreeJazz | 0.98 | 0.96 | 0.06 | 0.23 | 0.86 | 0.8 |
| MusicDelta_FunkJazz | 0.95 | 0.96 | 0.78 | 0.67 | 0.29 | 0.4 |
| MusicDelta_FusionJazz | 0.94 | 0.91 | 0.58 | 0.73 | 0.75 | 0.9 |
| MusicDelta_Gospel | 0.98 | 0.99 | 0.93 | - | 0.37 | 0.5 |
| MusicDelta_Grunge | 0.98 | 0.87 | 0.90 | 0.00 | 0.36 | 0.4 |
| MusicDelta_Hendrix | 1.00 | 0.85 | 0.89 | - | - | 0.2 |
| MusicDelta_LatinJazz | 0.97 | 0.95 | 0.64 | 0.00 | 0.82 | 0.6 |
| MusicDelta_ModalJazz | 0.96 | 0.99 | 0.54 | - | 0.86 | 0.9 |
| MusicDelta_Punk | 0.94 | 0.90 | 0.81 | 0.55 | 0.28 | 0.2 |
| MusicDelta_Reggae | 0.95 | 0.69 | 0.74 | - | 0.80 | 0.2 |
| MusicDelta_Rock | 1.00 | 0.83 | 1.00 | - | - | 0.1 |
| MusicDelta_Rockabilly | 1.00 | 0.92 | 0.99 | - | - | 0.2 |
| MusicDelta_Shadows | 0.98 | 1.00 | - | - | 0.63 | 0.3 |
| MusicDelta_SpeedMetal | 0.98 | 0.99 | 0.83 | - | 0.43 | 0.3 |
| MusicDelta_SwingJazz | 0.98 | 0.69 | 0.56 | - | 0.15 | 0.9 |
| MusicDelta_Zeppelin | 0.99 | 0.84 | 0.81 | - | 0.00 | 0.2 |
