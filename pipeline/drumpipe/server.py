"""Small job server the app talks to. Runs on the GPU PC (or a cloud GPU).

  uvicorn drumpipe.server:app --host 0.0.0.0 --port 8765

POST /jobs (multipart file)  -> {"id": ...}
GET  /jobs/{id}              -> {"status": queued|running|done|failed, ...}
GET  /jobs/{id}/chart        -> chart JSON
GET  /jobs/{id}/backing      -> drumless WAV
GET  /jobs/{id}/drums        -> drum stem WAV
GET  /jobs/{id}/midi         -> drums MIDI
POST /feedback (tutor report) -> written practice review (optional, see feedback.py)

Jobs run one at a time in a worker thread (one GPU). Unfinished jobs are picked
up again after a restart. Set DRUM_TOKEN to require
`Authorization: Bearer <token>` on every request.
"""
from __future__ import annotations

import json
import logging
import os
import queue
import secrets
import shutil
import threading
import traceback
import uuid
from pathlib import Path

from fastapi import Depends, FastAPI, File, Header, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, JSONResponse

from . import feedback
from .process import process_song

JOBS_DIR = Path(os.environ.get("DRUM_JOBS", "jobs")).resolve()
MAX_BYTES = 100 * 1024 * 1024
FORM_OVERHEAD = 64 * 1024  # multipart headers around the file
MAX_ATTEMPTS = 2  # a job that takes the server down twice is failed, not retried forever
ALLOWED = {".mp3", ".wav", ".flac", ".m4a", ".ogg"}

app = FastAPI(title="drum-practice pipeline")
_q: "queue.Queue[str]" = queue.Queue()
_lock = threading.Lock()
log = logging.getLogger("drumpipe.server")


@app.middleware("http")
async def _reject_large_uploads(request: Request, call_next):
    """Refuse by Content-Length, before the body is spooled to disk."""
    length = request.headers.get("content-length", "")
    if length.isdigit() and int(length) > MAX_BYTES + FORM_OVERHEAD:
        return JSONResponse({"detail": "file too large"}, status_code=413)
    return await call_next(request)


def _auth(authorization: str | None = Header(default=None)):
    token = os.environ.get("DRUM_TOKEN")
    if token and not secrets.compare_digest((authorization or "").encode(), f"Bearer {token}".encode()):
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


def _run_job(job: str):
    d = JOBS_DIR / job
    try:
        with _lock:
            status = json.loads(_status_path(job).read_text())
        _set_status(job, status="running", attempts=status.get("attempts", 0) + 1)
        song = next(d.glob("input.*"), None)
        if song is None:
            raise FileNotFoundError("the uploaded song is missing")
        out = process_song(song, d / "out", title=status.get("title"))
        _set_status(job, status="done", outputs=out)
    except Exception as e:  # report failures to the app instead of hanging
        log.exception("job %s failed", job)
        _set_status(job, status="failed", error=str(e) or type(e).__name__,
                    trace=traceback.format_exc()[-2000:])


def _worker():
    while True:
        job = _q.get()
        try:
            _run_job(job)
        except Exception:  # e.g. disk full while saving the status: later jobs must still run
            log.exception("could not record the result of job %s", job)
        finally:
            _q.task_done()


def _resume_jobs():
    """Queue jobs that a previous server process left unfinished, oldest first.

    The queue lives in memory. Without this, a restart leaves them "queued" or
    "running" forever and the app waits forever.
    """
    if not JOBS_DIR.is_dir():
        return
    found = []
    for p in JOBS_DIR.glob("*/status.json"):
        try:
            s = json.loads(p.read_text())
            if s.get("status") in ("queued", "running"):
                found.append((p.stat().st_mtime, p.parent.name, s))
        except (OSError, ValueError):
            log.exception("unreadable job status %s", p)
    for _, job, s in sorted(found, key=lambda x: x[:2]):
        if s["status"] == "running" and s.get("attempts", 0) >= MAX_ATTEMPTS:
            _set_status(job, status="failed", error="the server stopped while processing this song")
        else:
            _set_status(job, status="queued")
            _q.put(job)


_resume_jobs()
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
    try:
        with (d / f"input{ext}").open("wb") as f:
            while chunk := await file.read(1 << 20):
                size += len(chunk)
                if size > MAX_BYTES:
                    raise HTTPException(413, "file too large")
                f.write(chunk)
        if size == 0:
            raise HTTPException(400, "empty file")
        _set_status(job, status="queued", title=Path(file.filename).stem)
    except BaseException:  # also a cancelled request: leave no half-written job behind
        shutil.rmtree(d, ignore_errors=True)
        raise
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
