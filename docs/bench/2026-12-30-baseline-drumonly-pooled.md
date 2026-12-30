Config: {"bands": {"HH": [7000.0, 16000.0, 0.1], "KD": [30.0, 120.0, 0.3], "SD": [180.0, 2500.0, 0.3]}, "hop": 256, "input": "drum_only", "separator": "none", "sr": 44100, "transcriber": "baseline", "wait_s": 0.05, "window": 0.05} (differs from app defaults {"separator": "demucs", "subdivision": 4, "transcriber": "baseline"})

Tracks: 23

Mean = average over tracks that contain the class. Pooled F counts all hits of all tracks together, so false hits in tracks without the class count too.

| Class | mean F | mean P | mean R | tracks | pooled F | hits | found | false |
|---|---|---|---|---|---|---|---|---|
| KD | 0.765 | 0.689 | 0.936 | 23 | 0.729 | 1539 | 1429 | 955 |
| SD | 0.572 | 0.648 | 0.646 | 22 | 0.510 | 2654 | 1152 | 712 |
| HH | 0.725 | 0.646 | 0.927 | 20 | 0.692 | 2639 | 2451 | 1990 |
| TT | 0.000 | 0.000 | 0.000 | 7 | 0.000 | 90 | 0 | 0 |
| CY | 0.000 | 0.000 | 0.000 | 17 | 0.000 | 1002 | 0 | 0 |

| Track | KD | SD | HH | TT | CY | sec |
|---|---|---|---|---|---|---|
| MusicDelta_80sRock | 0.96 | 0.62 | - | - | 0.00 | 2.2 |
| MusicDelta_Beatles | 0.75 | 0.51 | - | 0.00 | - | 0.3 |
| MusicDelta_BebopJazz | 0.25 | 0.35 | 0.51 | - | 0.00 | 0.7 |
| MusicDelta_Britpop | 0.67 | 0.65 | 0.87 | - | 0.00 | 0.3 |
| MusicDelta_CoolJazz | 0.58 | 0.45 | 0.49 | - | 0.00 | 0.7 |
| MusicDelta_Country1 | 0.86 | - | 0.70 | - | - | 0.2 |
| MusicDelta_Disco | 0.64 | 0.65 | 0.89 | - | - | 0.8 |
| MusicDelta_FreeJazz | 0.74 | 0.20 | 0.06 | 0.00 | 0.00 | 0.8 |
| MusicDelta_FunkJazz | 0.64 | 0.67 | 0.78 | 0.00 | 0.00 | 0.3 |
| MusicDelta_FusionJazz | 0.81 | 0.51 | 0.58 | 0.00 | 0.00 | 0.8 |
| MusicDelta_Gospel | 0.94 | 0.66 | 0.93 | - | 0.00 | 0.5 |
| MusicDelta_Grunge | 0.80 | 0.55 | 0.90 | 0.00 | 0.00 | 0.3 |
| MusicDelta_Hendrix | 0.90 | 0.77 | 0.89 | - | - | 0.1 |
| MusicDelta_LatinJazz | 0.67 | 0.60 | 0.64 | 0.00 | 0.00 | 0.6 |
| MusicDelta_ModalJazz | 0.56 | 0.49 | 0.54 | - | 0.00 | 0.6 |
| MusicDelta_Punk | 0.85 | 0.77 | 0.81 | 0.00 | 0.00 | 0.3 |
| MusicDelta_Reggae | 0.93 | 0.41 | 0.74 | - | 0.00 | 0.1 |
| MusicDelta_Rock | 0.76 | 0.69 | 1.00 | - | - | 0.2 |
| MusicDelta_Rockabilly | 0.93 | 0.70 | 0.99 | - | - | 0.2 |
| MusicDelta_Shadows | 0.78 | 0.89 | - | - | 0.00 | 0.3 |
| MusicDelta_SpeedMetal | 0.93 | 0.61 | 0.83 | - | 0.00 | 0.3 |
| MusicDelta_SwingJazz | 0.66 | 0.39 | 0.56 | - | 0.00 | 0.8 |
| MusicDelta_Zeppelin | 0.97 | 0.47 | 0.81 | - | 0.00 | 0.1 |
