@echo off
REM Build LiteIPTV.exe locally (needs Python 3.10+ 64-bit from python.org)
setlocal
set VLC_VERSION=3.0.24
cd /d "%~dp0"

python -m pip install --upgrade pyinstaller -r requirements.txt || goto :err
python -m PyInstaller --noconfirm --windowed --name LiteIPTV --add-data "fonts;fonts" --add-data "android/app/src/main/assets/ksa;ksa" app.py || goto :err

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ErrorActionPreference='Stop';" ^
  "curl.exe -L --fail -o vlc.zip https://get.videolan.org/vlc/%VLC_VERSION%/win64/vlc-%VLC_VERSION%-win64.zip;" ^
  "if (Test-Path vlc_tmp) { Remove-Item vlc_tmp -Recurse -Force };" ^
  "Expand-Archive vlc.zip -DestinationPath vlc_tmp;" ^
  "$s=(Get-ChildItem vlc_tmp -Directory)[0].FullName; $d='dist/LiteIPTV/vlc';" ^
  "New-Item -ItemType Directory -Force $d | Out-Null;" ^
  "Copy-Item \"$s/libvlc.dll\",\"$s/libvlccore.dll\",\"$s/vlc-cache-gen.exe\" $d; Copy-Item \"$s/plugins\" $d -Recurse -Force;" ^
  "Remove-Item \"$d/plugins/gui\",\"$d/plugins/visualization\" -Recurse -Force -ErrorAction SilentlyContinue;" ^
  "Remove-Item vlc.zip, vlc_tmp -Recurse -Force" || goto :err

echo.
echo Done: dist\LiteIPTV\LiteIPTV.exe
pause
exit /b 0
:err
echo Build failed.
pause
exit /b 1
