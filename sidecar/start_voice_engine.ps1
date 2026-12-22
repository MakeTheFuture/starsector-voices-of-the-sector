param(
    [string]$BindHost = "127.0.0.1",
    [int]$Port = 18421,
    [string]$CacheDir = ""
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$VenvDir = Join-Path $ScriptDir ".venv"
$LocalPython = Join-Path $VenvDir "Scripts\python.exe"
$SetupMarker = Join-Path $VenvDir ".vots_setup_ok"

# Use the Voice Engine's own setup folder when ready; otherwise finish first-time setup with uv.
if (-not (Test-Path $SetupMarker)) {
    Write-Host "[Voices of the Sector] Setting up the Voice Engine for the first time."
    Write-Host "[Voices of the Sector] This downloads about 3 GB and usually takes 4 to 8 minutes on a 50 Mbps connection."
    if (-not (Get-Command uv -ErrorAction SilentlyContinue)) {
        Write-Host '[Voices of the Sector] The first-time setup needs the free "uv" installer. Get it from https://docs.astral.sh/uv/ and then run this file again.'
        exit 1
    }
    $env:UV_LINK_MODE = "copy"

    if (-not (Test-Path $LocalPython)) {
        Write-Host "[Voices of the Sector] Step 1 of 3: preparing the Voice Engine folder..."
        uv venv $VenvDir --python 3.12
        if ($LASTEXITCODE -ne 0) { Write-Host "[Voices of the Sector] The first-time setup did not finish. Check your internet connection and run this file again."; exit 1 }
    } else {
        Write-Host "[Voices of the Sector] Step 1 of 3: Voice Engine folder already prepared."
    }

    Write-Host "[Voices of the Sector] Step 2 of 3: downloading graphics card support for NVIDIA cards..."
    uv pip install --python $LocalPython torch==2.6.0 torchaudio==2.6.0 --index-url https://download.pytorch.org/whl/cu124
    if ($LASTEXITCODE -ne 0) { Write-Host "[Voices of the Sector] The first-time setup did not finish. Check your internet connection and run this file again."; exit 1 }

    Write-Host "[Voices of the Sector] Step 3 of 3: downloading the voice software..."
    uv pip install --python $LocalPython -e ($ScriptDir + "[qwen]")
    if ($LASTEXITCODE -ne 0) { Write-Host "[Voices of the Sector] The first-time setup did not finish. Check your internet connection and run this file again."; exit 1 }

    Set-Content -Path $SetupMarker -Value "0.4.0" -Encoding ASCII
    Write-Host "[Voices of the Sector] Setup finished. The voice models are downloaded the first time the Voice Engine starts."
}

if ($CacheDir -ne "") {
    $env:STARSECTOR_VO_CACHE_DIR = $CacheDir
}

# Load the voice models onto the graphics card at startup (set VOICEOVER_PRELOAD=0 to load on first use instead)
if (-not $env:VOICEOVER_PRELOAD) { $env:VOICEOVER_PRELOAD = "1" }
$env:PYTHONUNBUFFERED = "1"
$env:PYTHONUTF8 = "1"
$env:HF_HUB_VERBOSITY = "error"
Write-Host "[Voices of the Sector] Loading voice libraries (the very first launch can take 1 to 2 minutes)..."

& $LocalPython -m uvicorn server:app --app-dir $ScriptDir --host $BindHost --port $Port --log-level warning --no-access-log
