# Running the pipeline on the Windows GPU PC

1. Install Python 3.11, Git and FFmpeg (`winget install Gyan.FFmpeg`; audio-separator does not start without it). Install the NVIDIA driver.
2. In the repo:
   ```
   py -3.11 -m venv .venv
   .venv\Scripts\activate
   pip install torch --index-url https://download.pytorch.org/whl/cu124
   pip install -r pipeline\requirements-gpu.txt
   ```
3. Test data (not in the repo): `git clone https://github.com/CarlSouthall/MDBDrums C:\data\MDBDrums`, then `set DRUM_DATA=C:\data\MDBDrums`.
4. Separation + baseline bench:
   `python bench\run_bench.py --name demucs-baseline --input full_mix --separator demucs`
5. Job server for the app: `cd pipeline && uvicorn drumpipe.server:app --host 0.0.0.0 --port 8765` (set `DRUM_TOKEN` first).
6. Tom and cymbal detection: put `crnn-egmd.onnx` and `crnn-egmd.json` (project files, `models/crnn-egmd-v1`) in `%USERPROFILE%\.drumpipe\models`, then `powershell -ExecutionPolicy Bypass -File training\run_gpu.ps1`. It sets everything up and compares the transcribers on Demucs stems. Details: `training/README.md`.
7. Written practice feedback (optional, costs Claude API credit): `pip install -r pipeline\requirements-ai.txt`, set `ANTHROPIC_API_KEY` in the same window (never in the repo), then start the server as in step 5. `DRUM_AI_DAILY_LIMIT` caps requests per day (default 50, 0 = off).
