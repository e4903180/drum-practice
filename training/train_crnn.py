"""Train the small CRNN drum transcriber on E-GMD features (see prepare_egmd.py).

  python training/train_crnn.py --data <features dir> --out <run dir> --minutes 60

Uses the GPU when there is one. Writes model.pt (best on E-GMD validation),
model.onnx (what the pipeline loads) and log.jsonl. MDB Drums is never read here.
"""
from __future__ import annotations

import argparse
import json
import queue
import random
import sys
import threading
import time
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "pipeline"))
from drumpipe.features import FPS, N_BANDS  # noqa: E402

N_CLASSES = 5  # KD SD HH TT CY
THRESHOLDS = {"KD": 0.75, "SD": 0.7, "HH": 0.5, "TT": 0.85, "CY": 0.6}  # see docs/adr/0010


class CRNN(nn.Module):
    """log-band input (B, T, N_BANDS) of *linear* magnitudes -> logits (B, T, 5)."""

    def __init__(self, ch=(12, 24, 32), hidden=64, drop=0.2):
        super().__init__()
        layers, c, f = [], 2, N_BANDS
        for k in ch:
            layers += [nn.Conv2d(c, k, 3, padding=1, bias=False), nn.BatchNorm2d(k), nn.ReLU(),
                       nn.Conv2d(k, k, 3, padding=1, bias=False), nn.BatchNorm2d(k), nn.ReLU(),
                       nn.MaxPool2d((1, 3)), nn.Dropout(drop)]
            c, f = k, f // 3
        self.conv = nn.Sequential(*layers)
        self.gru = nn.GRU(c * f, hidden, num_layers=2, batch_first=True, bidirectional=True, dropout=drop)
        self.out = nn.Linear(2 * hidden, N_CLASSES)

    def forward(self, mag):
        x = torch.log10(1.0 + 10.0 * mag)
        d = torch.relu(x - torch.cat([x[:, :1], x[:, :-1]], 1))  # rise since last frame
        h = self.conv(torch.stack([x, 2 * d], 1))
        h = self.gru(h.transpose(1, 2).flatten(2))[0]
        return self.out(h)


def load_split(d: Path):
    out = []
    for f in sorted(d.glob("*.npz")):
        if f.name.endswith(".tmp.npz"):
            continue
        z = np.load(f)
        if len(z["mag"]) >= 100:
            out.append((z["mag"], z["onsets"]))
    return out


def targets(onsets, start, n):
    """1 on the onset frame, 0.5 next to it, with the nearest frame rounding."""
    y = np.zeros((n, N_CLASSES), np.float32)
    for t, c, _ in onsets:
        k, c = int(round(t * FPS)) - start, int(c)
        for off, v in ((0, 1.0), (-1, 0.5), (1, 0.5)):
            if 0 <= k + off < n:
                y[k + off, c] = max(y[k + off, c], v)
    return y


def crop(item, n, rng):
    mag, on = item
    s = rng.randrange(max(1, len(mag) - n + 1))
    m = mag[s:s + n].astype(np.float32)
    y = targets(on, s, len(m))
    if len(m) < n:
        m = np.pad(m, ((0, n - len(m)), (0, 0)))
        y = np.pad(y, ((0, n - len(y)), (0, 0)))
    return m, y


def augment(m, rng, np_rng, tilt_p=0.0):
    """Bridge e-kit recordings to acoustic drums in a mix: EQ, room, noise, level."""
    knots = np_rng.normal(0, 5, 7)  # smooth random EQ, about +-5 dB
    # Optional treble cut. Measured in ADR-0010.
    tilt = np.linspace(0, rng.uniform(-24, 6), N_BANDS) if rng.random() < tilt_p else 0
    m = m * 10 ** ((np.interp(np.linspace(0, 6, N_BANDS), np.arange(7), knots) + tilt) / 20)
    if rng.random() < 0.4:  # room tail: exponential smear in time
        a, wet = rng.uniform(0.75, 0.93), rng.uniform(0.05, 0.35)
        tail = np.empty_like(m)
        acc = np.zeros(N_BANDS, np.float32)
        for i in range(len(m)):
            acc = a * acc + (1 - a) * m[i]
            tail[i] = acc
        m = m + wet * 4 * tail
    if rng.random() < 0.5:  # noise floor / leftovers from separation
        lvl = 10 ** rng.uniform(-2.5, -0.3)
        tilt = np.linspace(1, 10 ** rng.uniform(-1, 0.3), N_BANDS)
        m = m + lvl * tilt * np_rng.rayleigh(1, m.shape)
    return (m * 10 ** (rng.uniform(-14, 6) / 20)).astype(np.float32)


def make_batch(data, tom_items, b, n, rng, np_rng, backing=None, backing_p=0.0, tilt_p=0.0):
    xs, ys = [], []
    for _ in range(b):
        # toms are rare: draw a third of the clips from files that have them
        m, y = crop(rng.choice(tom_items if rng.random() < 0.33 else data), n, rng)
        m = augment(m, rng, np_rng, tilt_p)
        if rng.random() < 0.15:  # denser patterns: overlay a second clip
            m2, y2 = crop(rng.choice(data), n, rng)
            m, y = m + rng.uniform(0.3, 1) * augment(m2, rng, np_rng, tilt_p), np.maximum(y, y2)
        if backing is not None and rng.random() < backing_p:  # music bleeding through the separation
            k = rng.randrange(backing.shape[1] - n + 1)
            music = backing[rng.randrange(len(backing)), k:k + n].astype(np.float32)
            m = m + 10 ** (rng.uniform(-35, 0) / 20) * m.max() / max(1e-3, music.max()) * music
        xs.append(m)
        ys.append(y)
    return torch.from_numpy(np.stack(xs)), torch.from_numpy(np.stack(ys))


def pick(p, th):
    """Local maxima above th, at least 40 ms apart. Returns frames."""
    c = np.where((p[1:-1] >= th) & (p[1:-1] >= p[:-2]) & (p[1:-1] > p[2:]))[0] + 1
    out = []
    for k in c:
        if out and k - out[-1] < 4:
            if p[k] > p[out[-1]]:
                out[-1] = k
        else:
            out.append(k)
    return np.array(out, int)


def pooled_f(probs, onsets, ths):
    """Pooled F per class with a +-50 ms greedy match, for each threshold."""
    res = np.zeros((len(ths), N_CLASSES))
    for c in range(N_CLASSES):
        for i, th in enumerate(ths):
            hit = nr = ne = 0
            for p, on in zip(probs, onsets):
                r, e = np.sort(on[on[:, 1] == c, 0]), pick(p[:, c], th) / FPS
                nr, ne, j = nr + len(r), ne + len(e), 0
                for t in r:
                    while j < len(e) and e[j] < t - 0.05:
                        j += 1
                    if j < len(e) and e[j] <= t + 0.05:
                        hit, j = hit + 1, j + 1
            res[i, c] = 2 * hit / max(1, nr + ne)
    return res


@torch.no_grad()
def predict(model, items, dev):
    model.eval()
    out = [torch.sigmoid(model(torch.from_numpy(m.astype(np.float32))[None].to(dev)))[0].cpu().numpy()
           for m, _ in items]
    model.train()
    return out


class Exported(nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, mag):
        return torch.sigmoid(self.m(mag))


def export_onnx(model, path: Path):
    model = model.cpu().eval()
    torch.onnx.export(Exported(model), (torch.rand(1, 300, N_BANDS),), str(path), input_names=["mag"],
                      output_names=["prob"], dynamic_axes={"mag": {1: "t"}, "prob": {1: "t"}},
                      opset_version=17, dynamo=False)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--data", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--minutes", type=float, default=60, help="training time; the LR schedule follows it")
    ap.add_argument("--batch", type=int, default=16)
    ap.add_argument("--frames", type=int, default=400)
    ap.add_argument("--lr", type=float, default=2e-3)
    ap.add_argument("--hidden", type=int, default=64)
    ap.add_argument("--eval-every", type=float, default=5, help="minutes")
    ap.add_argument("--workers", type=int, default=2)
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--backing", type=float, default=0.0, help="share of clips with music added (needs backing.npy)")
    ap.add_argument("--tilt", type=float, default=0.0, help="share of clips with a random treble cut")
    a = ap.parse_args()
    a.out.mkdir(parents=True, exist_ok=True)
    torch.manual_seed(a.seed)
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    train, val = load_split(a.data / "train"), load_split(a.data / "validation")
    toms = [d for d in train if (d[1][:, 1] == 3).any()]
    backing = np.load(a.data / "backing.npy") if a.backing else None
    print("backing clips:", None if backing is None else len(backing))
    rng = random.Random(1)
    val = rng.sample(val, min(150, len(val)))
    print(f"train {len(train)} files ({sum(len(d[0]) for d in train) / FPS / 3600:.1f} h, {len(toms)} with toms), "
          f"val {len(val)}, device {dev}", flush=True)

    model = CRNN(hidden=a.hidden).to(dev)
    print("parameters:", sum(p.numel() for p in model.parameters()))
    opt = torch.optim.AdamW(model.parameters(), a.lr, weight_decay=1e-3)
    pos = torch.tensor([2.0, 2.0, 2.0, 3.0, 2.5], device=dev)

    # Threads, not worker processes: the data set stays in memory once (also on Windows).
    batches: queue.Queue = queue.Queue(maxsize=8)

    def producer(seed):
        r, nr = random.Random(seed), np.random.default_rng(seed)
        while True:
            batches.put(make_batch(train, toms, a.batch, a.frames, r, nr, backing, a.backing, a.tilt))

    for w in range(a.workers):
        threading.Thread(target=producer, args=(a.seed * 100 + w,), daemon=True).start()
    ths = np.arange(0.1, 0.9, 0.1)
    t0, last, step, best, run = time.time(), time.time(), 0, -1.0, []
    while (frac := (time.time() - t0) / 60 / a.minutes) < 1:
        for g in opt.param_groups:  # short warm-up, then cosine
            g["lr"] = a.lr * min(1, (step + 1) / 200) * 0.5 * (1 + np.cos(np.pi * frac))
        x, y = batches.get()
        loss = nn.functional.binary_cross_entropy_with_logits(model(x.to(dev)), y.to(dev), pos_weight=pos)
        opt.zero_grad()
        loss.backward()
        nn.utils.clip_grad_norm_(model.parameters(), 1.0)
        opt.step()
        run.append(loss.item())
        step += 1
        if time.time() - last > a.eval_every * 60:
            f = pooled_f(predict(model, val, dev), [v[1] for v in val], ths)
            row = {"min": round((time.time() - t0) / 60, 1), "step": step, "loss": round(float(np.mean(run)), 4),
                   "val_f": [round(float(v), 3) for v in f.max(0)], "th": [round(float(ths[i]), 1) for i in f.argmax(0)]}
            with (a.out / "log.jsonl").open("a") as fh:
                fh.write(json.dumps(row) + "\n")
            print(row, flush=True)
            if f.max(0).mean() > best:
                best = f.max(0).mean()
                torch.save(model.state_dict(), a.out / "model.pt")
            last, run = time.time(), []
    f = pooled_f(predict(model, val, dev), [v[1] for v in val], ths)
    if f.max(0).mean() > best:
        torch.save(model.state_dict(), a.out / "model.pt")
    model.load_state_dict(torch.load(a.out / "model.pt", map_location=dev))
    export_onnx(model, a.out / "model.onnx")
    (a.out / "model.json").write_text(json.dumps({"thresholds": THRESHOLDS}, indent=1))
    print("done", step, "steps, final val", f.max(0).round(3), flush=True)


if __name__ == "__main__":
    main()
