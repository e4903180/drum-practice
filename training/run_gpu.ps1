# One command for the Windows GPU PC. From the repo root:
#   powershell -ExecutionPolicy Bypass -File training\run_gpu.ps1
#
# 1. sets up .venv (torch with CUDA, Demucs via audio-separator)
# 2. scores baseline and CRNN on Demucs stems of MDB Drums (what the app really feeds the transcriber)
# 3. with -Train: trains a bigger-data version on the GPU and scores that too
# Every step can be rerun; finished downloads, features and bench tracks are skipped.
param(
    [string]$Data = "C:\data\drums",
    [string]$Models = "$env:USERPROFILE\.drumpipe\models",
    [switch]$Train,
    [int]$Kits = 12,
    [int]$Minutes = 120
)
$ErrorActionPreference = "Stop"
Set-Location (Split-Path $PSScriptRoot)
function Run { param([string]$Exe) & $Exe @args; if ($LASTEXITCODE -ne 0) { throw "failed: $Exe $args" } }

New-Item -ItemType Directory -Force $Data, $Models | Out-Null
if (-not (Test-Path .venv)) { Run py -3.11 -m venv .venv }
$py = ".venv\Scripts\python.exe"
Run $py -m pip install -q torch --index-url https://download.pytorch.org/whl/cu128
Run $py -m pip install -q -r pipeline\requirements-gpu.txt -r training\requirements.txt

if (-not (Test-Path "$Data\MDBDrums")) { Run git clone --depth 1 https://github.com/CarlSouthall/MDBDrums "$Data\MDBDrums" }
$env:DRUM_DATA = "$Data\MDBDrums"
$env:DRUM_MODELS = $Models

Run $py bench\run_bench.py --name demucs-baseline --input full_mix --separator demucs --transcriber baseline
if (Test-Path "$Models\crnn-egmd.onnx") {
    Run $py bench\run_bench.py --name demucs-crnn --input full_mix --separator demucs --transcriber crnn
    Run $py bench\run_bench.py --name demucs-crnn-hhb --input full_mix --separator demucs --transcriber crnn-hh-baseline
    Write-Host "`nbaseline -> crnn"; & $py bench\run_bench.py --compare demucs-baseline demucs-crnn
    Write-Host "`nbaseline -> crnn with the baseline's hi-hat"; & $py bench\run_bench.py --compare demucs-baseline demucs-crnn-hhb
} else {
    Write-Host "No $Models\crnn-egmd.onnx: skipping the CRNN on Demucs stems."
}

if ($Train) {
    Run $py training\prepare_egmd.py --out "$Data\egmd" --kits $Kits
    $ns = "$Data\nsynth-valid.jsonwav.tar.gz"
    if (-not (Test-Path $ns)) { Run curl.exe -fL -o $ns https://storage.googleapis.com/download.magenta.tensorflow.org/datasets/nsynth/nsynth-valid.jsonwav.tar.gz }
    if (-not (Test-Path "$Data\egmd\backing.npy")) { Run $py training\prepare_backing.py --nsynth $ns --out "$Data\egmd\backing.npy" }
    $out = "$Data\runs\crnn-gpu"
    Run $py training\train_crnn.py --data "$Data\egmd" --out $out --minutes $Minutes --hidden 128 --batch 64 --workers 3
    New-Item -ItemType Directory -Force "$out\models" | Out-Null
    Copy-Item "$out\model.onnx" "$out\models\crnn-egmd.onnx"
    Copy-Item "$out\model.json" "$out\models\crnn-egmd.json"
    $env:DRUM_MODELS = "$out\models"
    Run $py bench\run_bench.py --name demucs-crnn-gpu --input full_mix --separator demucs --transcriber crnn
    & $py bench\run_bench.py --compare demucs-baseline demucs-crnn-gpu
}
Write-Host "Reports: bench\runs\<name>\report.md"
