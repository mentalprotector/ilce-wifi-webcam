@echo off
setlocal
set "SONY_INSTALL=%~dp0Install-SonyWifiWebcam.ps1"
powershell.exe -NoProfile -Command "$q=[char]34; $arg='-NoProfile -File '+$q+$env:SONY_INSTALL+$q; try { $p=Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') -ArgumentList $arg -Verb RunAs -Wait -PassThru -ErrorAction Stop; exit $p.ExitCode } catch { Write-Host $_.Exception.Message; exit 1 }"
if errorlevel 1 (
  echo Camera registration was not completed.
  pause
  exit /b 1
)
echo Sony WiFi Webcam camera source installed.
pause
