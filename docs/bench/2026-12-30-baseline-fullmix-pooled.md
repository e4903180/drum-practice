Config: {"bands": {"HH": [7000.0, 16000.0, 0.1], "KD": [30.0, 120.0, 0.3], "SD": [180.0, 2500.0, 0.3]}, "hop": 256, "input": "full_mix", "separator": "none", "sr": 44100, "transcriber": "baseline", "wait_s": 0.05, "window": 0.05} (differs from app defaults {"separator": "demucs", "subdivision": 4, "transcriber": "baseline"})

Tracks: 23

Mean = average over tracks that contain the class. Pooled F counts all hits of all tracks together, so false hits in tracks without the class count too.

| Class | mean F | mean P | mean R | tracks | pooled F | hits | found | false |
|---|---|---|---|---|---|---|---|---|
| KD | 0.428 | 0.455 | 0.498 | 23 | 0.426 | 1539 | 675 | 958 |
| SD | 0.314 | 0.698 | 0.254 | 22 | 0.248 | 2654 | 411 | 247 |
| HH | 0.643 | 0.571 | 0.845 | 20 | 0.664 | 2639 | 2340 | 2072 |
| TT | 0.000 | 0.000 | 0.000 | 7 | 0.000 | 90 | 0 | 0 |
| CY | 0.000 | 0.000 | 0.000 | 17 | 0.000 | 1002 | 0 | 0 |

| Track | KD | SD | HH | TT | CY | sec |
|---|---|---|---|---|---|---|
| MusicDelta_80sRock | 0.64 | 0.20 | - | - | 0.00 | 2.0 |
| MusicDelta_Beatles | 0.00 | 0.00 | - | 0.00 | - | 0.3 |
| MusicDelta_BebopJazz | 0.22 | 0.04 | 0.51 | - | 0.00 | 0.7 |
| MusicDelta_Britpop | 0.40 | 0.06 | 0.82 | - | 0.00 | 0.2 |
| MusicDelta_CoolJazz | 0.11 | 0.01 | 0.49 | - | 0.00 | 1.0 |
| MusicDelta_Country1 | 0.78 | - | 0.41 | - | - | 0.4 |
| MusicDelta_Disco | 0.12 | 0.34 | 0.89 | - | - | 1.2 |
| MusicDelta_FreeJazz | 0.27 | 0.12 | 0.05 | 0.00 | 0.00 | 0.9 |
| MusicDelta_FunkJazz | 0.33 | 0.55 | 0.76 | 0.00 | 0.00 | 0.4 |
| MusicDelta_FusionJazz | 0.52 | 0.45 | 0.53 | 0.00 | 0.00 | 0.9 |
| MusicDelta_Gospel | 0.66 | 0.39 | 0.85 | - | 0.00 | 0.9 |
| MusicDelta_Grunge | 0.76 | 0.12 | 0.80 | 0.00 | 0.00 | 0.3 |
| MusicDelta_Hendrix | 0.61 | 0.16 | 0.48 | - | - | 0.2 |
| MusicDelta_LatinJazz | 0.35 | 0.42 | 0.64 | 0.00 | 0.00 | 0.6 |
| MusicDelta_ModalJazz | 0.12 | 0.31 | 0.54 | - | 0.00 | 0.9 |
| MusicDelta_Punk | 0.58 | 0.44 | 0.70 | 0.00 | 0.00 | 0.4 |
| MusicDelta_Reggae | 0.60 | 0.63 | 0.42 | - | 0.00 | 0.2 |
| MusicDelta_Rock | 0.67 | 0.50 | 0.79 | - | - | 0.1 |
| MusicDelta_Rockabilly | 0.66 | 0.47 | 0.96 | - | - | 0.2 |
| MusicDelta_Shadows | 0.11 | 0.88 | - | - | 0.00 | 0.1 |
| MusicDelta_SpeedMetal | 0.13 | 0.20 | 0.91 | - | 0.00 | 0.2 |
| MusicDelta_SwingJazz | 0.40 | 0.12 | 0.53 | - | 0.00 | 0.5 |
| MusicDelta_Zeppelin | 0.80 | 0.48 | 0.77 | - | 0.00 | 0.1 |
