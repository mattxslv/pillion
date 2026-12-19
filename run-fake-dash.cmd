@echo off
rem Fake NMAX dash for desk testing with the real iPhone (no bike needed).
rem Phone and PC on the same Wi-Fi. In the app: NAV TEST > "Test dash on PC" = the address printed below.
rem If Windows Firewall asks, allow Python on Private networks.
cd /d "%~dp0"
start "" http://localhost:8766
python -I "%~dp0tools\dashemu\dash_emulator.py" --lan --web 8766 --out "%TEMP%\fake-dash"
pause
