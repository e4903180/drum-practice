Config: {"from_baseline": [], "input": "full_mix", "model_file": "crnn-egmd.onnx", "separator": "none", "thresholds": {"CY": 0.6, "HH": 0.5, "KD": 0.75, "SD": 0.7, "TT": 0.85}, "transcriber": "crnn", "version": "v1", "window": 0.05} (differs from app defaults {"separator": "demucs", "subdivision": 4, "transcriber": "baseline"})

Tracks: 23

Mean = average over tracks that contain the class. Pooled F counts all hits of all tracks together, so false hits in tracks without the class count too.

| Class | mean F | mean P | mean R | tracks | pooled F | hits | found | false |
|---|---|---|---|---|---|---|---|---|
| KD | 0.749 | 0.823 | 0.719 | 23 | 0.766 | 1539 | 1121 | 265 |
| SD | 0.600 | 0.689 | 0.578 | 22 | 0.585 | 2654 | 1287 | 462 |
| HH | 0.602 | 0.670 | 0.686 | 20 | 0.725 | 2639 | 2060 | 987 |
| TT | 0.236 | 0.267 | 0.247 | 7 | 0.183 | 90 | 29 | 198 |
| CY | 0.320 | 0.376 | 0.532 | 17 | 0.493 | 1002 | 573 | 751 |

| Track | KD | SD | HH | TT | CY | sec |
|---|---|---|---|---|---|---|
| MusicDelta_80sRock | 0.98 | 0.18 | - | - | 0.21 | 0.9 |
| MusicDelta_Beatles | 0.88 | 0.67 | - | 0.65 | - | 0.3 |
| MusicDelta_BebopJazz | 0.41 | 0.45 | 0.73 | - | 0.23 | 1.1 |
| MusicDelta_Britpop | 0.84 | 0.58 | 0.73 | - | 0.04 | 0.4 |
| MusicDelta_CoolJazz | 0.28 | 0.28 | 0.62 | - | 0.21 | 1.0 |
| MusicDelta_Country1 | 0.95 | - | 0.40 | - | - | 0.4 |
| MusicDelta_Disco | 0.73 | 0.68 | 0.91 | - | - | 1.4 |
| MusicDelta_FreeJazz | 0.44 | 0.59 | 0.10 | 0.28 | 0.72 | 1.1 |
| MusicDelta_FunkJazz | 0.59 | 0.76 | 0.91 | 0.29 | 0.40 | 0.7 |
| MusicDelta_FusionJazz | 0.77 | 0.67 | 0.59 | 0.43 | 0.61 | 1.2 |
| MusicDelta_Gospel | 0.89 | 0.72 | 0.55 | - | 0.10 | 0.6 |
| MusicDelta_Grunge | 0.98 | 0.69 | 0.62 | 0.00 | 0.02 | 0.4 |
| MusicDelta_Hendrix | 0.95 | 0.78 | 0.45 | - | - | 0.2 |
| MusicDelta_LatinJazz | 0.69 | 0.85 | 0.80 | 0.00 | 0.65 | 0.8 |
| MusicDelta_ModalJazz | 0.43 | 0.55 | 0.79 | - | 0.76 | 1.2 |
| MusicDelta_Punk | 0.77 | 0.52 | 0.47 | 0.00 | 0.20 | 0.2 |
| MusicDelta_Reggae | 0.68 | 0.15 | 0.31 | - | 0.00 | 0.1 |
| MusicDelta_Rock | 0.92 | 0.62 | 0.43 | - | - | 0.1 |
| MusicDelta_Rockabilly | 0.96 | 0.79 | 0.82 | - | - | 0.1 |
| MusicDelta_Shadows | 0.39 | 0.84 | - | - | 0.02 | 0.1 |
| MusicDelta_SpeedMetal | 0.95 | 0.73 | 0.91 | - | 0.19 | 0.1 |
| MusicDelta_SwingJazz | 0.81 | 0.44 | 0.64 | - | 0.40 | 0.4 |
| MusicDelta_Zeppelin | 0.97 | 0.64 | 0.28 | - | 0.67 | 0.1 |
