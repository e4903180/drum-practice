"""Small job server the app talks to. Runs on the GPU PC (or a cloud GPU).

  uvicorn drumpipe.server:app --host 0.0.0.0 --port 8765

POST /jobs (multipart file)  -> {"id": ...}
GET  /jobs/{id}              -> {"status": queued|running|done|failed, ...}
GET  /jobs/{id}/chart        -> chart JSON
GET  /jobs/{id}/backing      -> drumless WAV
GET  /jobs/{id}/drums        -> drum stem WAV
GET  /jobs/{id}/midi         -> drums MIDI
POST /feedback (tutor report) -> written practice review (optional, see feedback.py)

Jobs run one at a time in a worker thread (one GPU). Set DRUM_TOKEN to
require `Authorization: Bearer <token>` on every request.
"""
from __future__ import annotations

import json
import os
import queue
import threading
import traceback
import uuid
from pathlib import Path

from fastapi import Depends, FastAPI, File, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse

from . import feedback
from .process import process_song

JOBS_DIR = Path(os.environ.get("DRUM_JOBS", "jobs")).resolve()
MAX_BYTES = 100 * 1024 * 1024
ALLOWED = {".mp3", ".wav", ".flac", ".m4a", ".ogg"}

app = FastAPI(title="drum-practice pipeline")
_q: "queue.Queue[str]" = queue.Queue()
_lock = threading.Lock()


def _auth(authorization: str | None = Header(default=None)):
    token = os.environ.get("DRUM_TOKEN")
    if token and authorization != f"Bearer {token}":
        raise HTTPException(401, "bad token")


def _status_path(job: str) -> Path:
    return JOBS_DIR / job / "status.json"


def _set_status(job: str, **kw):
    with _lock:
        p = _status_path(job)
        cur = json.loads(p.read_text()) if p.exists() else {}
        cur.update(kw)
        tmp = p.with_suffix(".tmp")
        tmp.write_text(json.dumps(cur))
        os.replace(tmp, p)  # atomic, so readers never see a half-written file


def _worker():
    while True:
        job = _q.get()
        d = JOBS_DIR / job
        try:
            _set_status(job, status="running")
            song = next(d.glob("input.*"))
            out = process_song(song, d / "out")
            _set_status(job, status="done", outputs=out)
        except Exception as e:  # report failures to the app instead of hanging
            _set_status(job, status="failed", error=str(e), trace=traceback.format_exc()[-2000:])
        finally:
            _q.task_done()


threading.Thread(target=_worker, daemon=True).start()


@app.post("/jobs", dependencies=[Depends(_auth)])
async def create_job(file: UploadFile = File(...)):
    ext = Path(file.filename or "").suffix.lower()
    if ext not in ALLOWED:
        raise HTTPException(415, f"unsupported file type {ext!r}")
    job = uuid.uuid4().hex
    d = JOBS_DIR / job
    d.mkdir(parents=True)
    size = 0
    with (d / f"input{ext}").open("wb") as f:
        while chunk := await file.read(1 << 20):
            size += len(chunk)
            if size > MAX_BYTES:
                raise HTTPException(413, "file too large")
            f.write(chunk)
    _set_status(job, status="queued", title=Path(file.filename).stem)
    _q.put(job)
    return {"id": job}


def _job(job: str) -> dict:
    if not all(c in "0123456789abcdef" for c in job) or len(job) != 32:
        raise HTTPException(404)
    p = _status_path(job)
    with _lock:
        if not p.exists():
            raise HTTPException(404)
        return json.loads(p.read_text())


@app.get("/jobs/{job}", dependencies=[Depends(_auth)])
def get_job(job: str):
    s = _job(job)
    s.pop("outputs", None)
    s.pop("trace", None)
    return s


@app.get("/jobs/{job}/{kind}", dependencies=[Depends(_auth)])
def get_output(job: str, kind: str):
    s = _job(job)
    key = {"chart": "chart", "backing": "backing", "drums": "drums", "midi": "midi"}.get(kind)
    if key is None:
        raise HTTPException(404)
    if s.get("status") != "done" or not s["outputs"].get(key):
        raise HTTPException(409, "not ready")
    return FileResponse(s["outputs"][key])


@app.post("/feedback", dependencies=[Depends(_auth)])
def create_feedback(report: feedback.TutorReport) -> feedback.Feedback:
    try:
        return feedback.write_feedback(report)
    except feedback.FeedbackUnavailable as e:
        raise HTTPException(503, str(e))
    except feedback.LimitReached as e:
        raise HTTPException(429, str(e))
    except feedback.FeedbackFailed as e:
        raise HTTPException(502, str(e))
