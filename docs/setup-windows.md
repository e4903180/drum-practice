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
6. omnizart (optional): install Docker Desktop with WSL2 GPU support, then
   `docker build -t drum-practice/omnizart pipeline\docker\omnizart`, then run the bench with `--transcriber omnizart --input drum_only --separator none`.
7. Written practice feedback (optional, costs Claude API credit): `pip install -r pipeline\requirements-ai.txt`, set `ANTHROPIC_API_KEY` in the same window (never in the repo), then start the server as in step 5. `DRUM_AI_DAILY_LIMIT` caps requests per day (default 50, 0 = off).
