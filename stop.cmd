@echo off
REM Stop backend (8089) and the workspace MySQL instance (3307).
REM The system MySQL80 service on 3306 is left alone.
REM The exit code is passed through: non-zero when a port is still listening.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0stop.ps1"
set "CODE=%ERRORLEVEL%"
if not "%CODE%"=="0" echo [ERROR] stop.ps1 finished with exit code %CODE%.
exit /b %CODE%
