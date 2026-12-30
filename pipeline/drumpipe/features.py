"""Band spectrogram shared by model training and inference (numpy only).

Training stores the *linear* band magnitudes so augmentation (gain, EQ, noise)
can work on them; the log compression is the first layer of the network.
"""
from __future__ import annotations

import numpy as np

SR = 44100
HOP = 441  # 100 frames per second
N_FFT = 2048
FPS = SR // HOP
FMIN, FMAX, BANDS_PER_OCTAVE = 25.0, 18000.0, 12


def _filterbank() -> np.ndarray:
    n = int(np.floor(BANDS_PER_OCTAVE * np.log2(FMAX / FMIN))) + 1
    freqs = FMIN * 2.0 ** (np.arange(n) / BANDS_PER_OCTAVE)
    bins = np.unique(np.round(freqs * N_FFT / SR).astype(int))
    fb = np.zeros((len(bins) - 2, N_FFT // 2 + 1), np.float32)
    for i, (lo, mid, hi) in enumerate(zip(bins, bins[1:], bins[2:])):
        fb[i, lo:mid + 1] = np.linspace(0, 1, mid - lo + 1)
        fb[i, mid:hi + 1] = np.linspace(1, 0, hi - mid + 1)
    return fb / fb.sum(1, keepdims=True)


FILTERBANK = _filterbank()
N_BANDS = len(FILTERBANK)


def band_magnitudes(y: np.ndarray) -> np.ndarray:
    """Mono 44.1 kHz audio -> (frames, N_BANDS) float32. Frame k is centred on k * HOP.

    Audio is peak-normalised first, so the features don't depend on file level.
    """
    y = np.asarray(y, np.float32)
    peak = float(np.abs(y).max()) if len(y) else 0.0
    if peak > 0:
        y = y / peak
    n = len(y) // HOP + 1
    pad = np.pad(y, (N_FFT // 2, N_FFT))
    win = np.hanning(N_FFT).astype(np.float32)
    out = np.empty((n, N_BANDS), np.float32)
    frames = np.lib.stride_tricks.sliding_window_view(pad, N_FFT)[::HOP][:n]
    for i in range(0, n, 1024):  # chunks keep memory flat on long songs
        out[i:i + 1024] = np.abs(np.fft.rfft(frames[i:i + 1024] * win, axis=1)) @ FILTERBANK.T
    return out

