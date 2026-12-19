@echo off
rem Pillion NMAX native-navigation simulator (Windows). Usage: run-simulator.cmd [--help for options]
rem First run downloads Gradle + dependencies; later runs start in a few seconds.
setlocal
cd /d "%~dp0"
call "%~dp0gradlew.bat" -q :navsim:installDist || (echo Build failed - see output above. & exit /b 1)
call "%~dp0navsim\build\install\navsim\bin\navsim.bat" %*
