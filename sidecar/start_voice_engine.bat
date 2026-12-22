@echo off
setlocal
title Voices of the Sector - Voice Engine
set "SCRIPT_DIR=%~dp0"
if "%SCRIPT_DIR:~-1%"=="\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"
set "LOCAL_PYTHON=%SCRIPT_DIR%\.venv\Scripts\python.exe"
set "SETUP_MARKER=%SCRIPT_DIR%\.venv\.vots_setup_ok"

REM Use the Voice Engine's own setup folder when ready; otherwise finish first-time setup with uv.
REM (goto labels are used instead of if/else blocks so folder names containing parentheses are safe)
if exist "%SETUP_MARKER%" goto launch
goto setup_new

:setup_new
echo [Voices of the Sector] Setting up the Voice Engine for the first time.
echo [Voices of the Sector] This downloads about 3 GB and usually takes 4 to 8 minutes on a 50 Mbps connection.
where uv >nul 2>nul
if errorlevel 1 goto need_uv
set "UV_LINK_MODE=copy"

if exist "%LOCAL_PYTHON%" goto step1_done
echo [Voices of the Sector] Step 1 of 3: preparing the Voice Engine folder...
uv venv "%SCRIPT_DIR%\.venv" --python 3.12
if errorlevel 1 goto setup_failed
goto step2

:step1_done
echo [Voices of the Sector] Step 1 of 3: Voice Engine folder already prepared.

:step2
echo [Voices of the Sector] Step 2 of 3: downloading graphics card support for NVIDIA cards...
uv pip install --python "%LOCAL_PYTHON%" torch==2.6.0 torchaudio==2.6.0 --index-url https://download.pytorch.org/whl/cu124
if errorlevel 1 goto setup_failed

echo [Voices of the Sector] Step 3 of 3: downloading the voice software...
uv pip install --python "%LOCAL_PYTHON%" -c "%SCRIPT_DIR%\constraints.txt" -e "%SCRIPT_DIR%[qwen]"
if errorlevel 1 goto setup_failed

echo 0.4.0>"%SETUP_MARKER%"
echo [Voices of the Sector] Setup finished. The voice models are downloaded the first time the Voice Engine starts.
goto launch

:need_uv
echo [Voices of the Sector] The first-time setup needs the free "uv" installer. Get it from https://docs.astral.sh/uv/ and then run this file again.
pause
exit /b 1

:setup_failed
echo [Voices of the Sector] The first-time setup did not finish. Check your internet connection and run this file again.
pause
exit /b 1

:launch
REM Load the voice models onto the graphics card at startup (set VOICEOVER_PRELOAD=0 to load on first use instead)
if not defined VOICEOVER_PRELOAD set "VOICEOVER_PRELOAD=1"
set "PYTHONUNBUFFERED=1"
set "PYTHONUTF8=1"
set "HF_HUB_VERBOSITY=error"
echo [Voices of the Sector] Loading voice libraries (the very first launch can take 1 to 2 minutes)...

"%LOCAL_PYTHON%" -m uvicorn server:app --app-dir "%SCRIPT_DIR%" --host 127.0.0.1 --port 18421 --log-level warning --no-access-log

echo.
echo [Voices of the Sector] The Voice Engine has stopped. Close this window, or run this file again to restart it.
pause
