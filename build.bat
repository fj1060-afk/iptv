@echo off
REM Build LiteIPTV.exe locally (needs Python 3.10+ 64-bit from python.org)
setlocal
set VLC_VERSION=3.0.24
set VLC_SHA256=fcf30850371ad10c9373cc4f0f4501e7dee49e3e9ae9f20c72fb2661a1ca6323
cd /d "%~dp0"

python -m pip install --require-hashes --only-binary=:all: -r requirements-build.txt || goto :err
python -m PyInstaller --noconfirm --windowed --name LiteIPTV --add-data "fonts;fonts" --add-data "android/app/src/main/assets/ksa;ksa" app.py || goto :err

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
  "$ErrorActionPreference='Stop';" ^
  "curl.exe -L --fail -o vlc.zip https://get.videolan.org/vlc/%VLC_VERSION%/win64/vlc-%VLC_VERSION%-win64.zip;" ^
  "if ((Get-FileHash vlc.zip -Algorithm SHA256).Hash -ne '%VLC_SHA256%') { throw 'VLC file is not the expected one' };" ^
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
