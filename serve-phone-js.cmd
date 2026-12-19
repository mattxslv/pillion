@echo off
rem Rebuilds navcore.js and serves /phonejs on your LAN so the iPhone app can hot-reload it.
rem In the app: NAV TEST > Script URL = an address printed below > Reload script.
setlocal enabledelayedexpansion
cd /d "%~dp0"
call "%~dp0gradlew.bat" -q :navcore:syncPhoneJs || (echo Build failed. & exit /b 1)
echo.
echo Enter one of these in the app's Script URL field (phone on the same Wi-Fi):
for /f "tokens=2 delims=:" %%a in ('ipconfig ^| findstr /c:"IPv4"') do (
  set ip=%%a
  echo   http://!ip: =!:8765/
)
echo (If Windows Firewall asks, allow Python on Private networks.)
echo.
echo Browser simulator: http://localhost:8765/sim.html
echo.
python -I "%~dp0tools\phonejs\serve.py" 8765 --lan
