@echo off
setlocal
cd /d "%~dp0"
title ILCE Quality Lab
echo Close other viewers. Keep the camera cool. DEL exits the camera app.
echo.
echo [D] Diagnose: camera + local link + video, about 110 seconds
echo [1] Quick: fixed profiles, about 90 seconds
echo [2] Confirm: balanced / cadence / cadence / balanced, about 4 minutes
echo [3] Camera-only check, about 20 seconds
echo [4] Optional higher bitrate, about 75 seconds ^(stop at a heat warning^)
echo [5] Optional aspect controls, about 90 seconds
echo [6] Optional source-only frontier sizes, about 40 seconds
echo [7] Optional adaptive sender and queue tests, about 90 seconds
echo [8] Optional native timing and compression controls, about 110 seconds
echo [9] Lower bandwidth options, about 75 seconds
echo [L] Optional synthetic link only, up to 25 MiB, 25 sec
choice /C 123456789LD /N /M "Choose D [recommended], 1-9 or L: "
if errorlevel 255 exit /b 2
if not errorlevel 1 exit /b 2
set "test=quick"
if errorlevel 2 set "test=confirm"
if errorlevel 3 set "test=source"
if errorlevel 4 set "test=bitrate"
if errorlevel 5 set "test=geometry"
if errorlevel 6 set "test=ceiling"
if errorlevel 7 set "test=adaptive"
if errorlevel 8 set "test=tuning"
if errorlevel 9 set "test=network"
if errorlevel 10 set "test=link"
if errorlevel 11 set "test=diagnose"
where py.exe >nul 2>nul
if errorlevel 1 (
  python.exe -I -c "import sys; sys.exit(sys.version_info < (3,9))" >nul 2>&1
  if errorlevel 1 (
    echo Python 3.9 or newer is required. See README.
    pause
    exit /b 2
  )
  python.exe -B run.py --suite %test%
) else (
  py.exe -3 -B run.py --suite %test%
)
echo.
pause
