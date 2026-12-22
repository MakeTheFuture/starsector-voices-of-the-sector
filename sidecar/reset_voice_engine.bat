@echo off
setlocal
title Voices of the Sector - Reset Voice Engine
REM ---------------------------------------------------------------------------------------------
REM Reset helper for the Voices of the Sector Voice Engine.
REM It only ever touches two folders that sit right next to this file, and it asks before deleting.
REM It never touches your Starsector saves, your game files or your list of ignored lines.
REM (goto labels are used instead of if/else blocks so folder names containing parentheses are safe)
REM ---------------------------------------------------------------------------------------------
set "SCRIPT_DIR=%~dp0"
if "%SCRIPT_DIR:~-1%"=="\" set "SCRIPT_DIR=%SCRIPT_DIR:~0,-1%"
set "CLIPS_DIR=%SCRIPT_DIR%\audio_cache\clips"
set "SETUP_DIR=%SCRIPT_DIR%\.venv"

REM Make sure this file is really inside the Voice Engine folder before doing anything.
if not exist "%SCRIPT_DIR%\server.py" goto wrong_place

:menu
echo.
echo  Voices of the Sector - Reset Voice Engine
echo  ------------------------------------------
echo  Close the Voice Engine window first if it is open.
echo.
echo   [1] Clear saved voice audio cache (keeps the Voice Engine setup, character voices and ignored lines)
echo   [2] Reinstall Voice Engine (removes its setup folder so the next launch builds it again from scratch)
echo   [3] Cancel
echo.
choice /c 123 /n /m "Type 1, 2 or 3: "
if errorlevel 3 goto cancelled
if errorlevel 2 goto ask_reinstall
if errorlevel 1 goto ask_clear
goto cancelled

:ask_clear
set "TARGET_DIR=%CLIPS_DIR%"
echo.
echo  This will delete the saved voice audio in this folder:
echo    %TARGET_DIR%
echo  Lines are simply made again the next time they are needed. Nothing else is removed.
goto confirm

:ask_reinstall
set "TARGET_DIR=%SETUP_DIR%"
echo.
echo  This will delete the Voice Engine setup in this folder:
echo    %TARGET_DIR%
echo  The next time you start the Voice Engine it downloads and installs everything again (a few minutes).
goto confirm

:confirm
choice /c YN /n /m "Are you sure? (Y = delete, N = cancel): "
if errorlevel 2 goto cancelled

REM Last safety check: the folder to delete must sit directly inside this Voice Engine folder.
if /i "%TARGET_DIR%"=="%CLIPS_DIR%" goto delete_it
if /i "%TARGET_DIR%"=="%SETUP_DIR%" goto delete_it
goto cancelled

:delete_it
if not exist "%TARGET_DIR%" goto nothing_to_do
rmdir /s /q "%TARGET_DIR%"
if exist "%TARGET_DIR%" goto delete_failed
echo.
echo  Done. The folder was removed.
goto finished

:nothing_to_do
echo.
echo  Nothing to remove: that folder does not exist (it may already be clean).
goto finished

:delete_failed
echo.
echo  Some files could not be removed. Close the Voice Engine window and Starsector, then run this file again.
goto finished

:wrong_place
echo.
echo  This file must stay inside the Voice Engine folder (next to server.py). Nothing was changed.
goto finished

:cancelled
echo.
echo  Cancelled. Nothing was changed.

:finished
echo.
pause
endlocal
exit /b 0
