@echo off
REM M5 backend acceptance: run verify_m5.py against backend 8089 and MySQL.
REM Password is passed only through MYSQL_PWD. Keep this file 100%% ASCII.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m5"
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
if not defined DB_USERNAME set "DB_USERNAME=root"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m5.log"
if not exist "%DIR%" mkdir "%DIR%"
set "MYSQL_PWD=%DB_PASSWORD%"

if defined DB_PORT goto :port_ready
if exist "%~dp0..\temporary\ferry-db.port" for /f "usebackq delims=" %%i in ("%~dp0..\temporary\ferry-db.port") do set "DB_PORT=%%i"
if not defined DB_PORT set "DB_PORT=3307"
:port_ready

if defined FERRY_MYSQL_BIN goto :mysql_ready
where mysql >nul 2>&1
if not errorlevel 1 (
    set "MYSQL_BIN=mysql"
    goto :mysql_ok
)
for /f "delims=" %%i in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0..\mysql-bin.ps1" client 2^>nul') do set "MYSQL_BIN=%%i"
if defined MYSQL_BIN goto :mysql_ok
echo [ERROR] mysql client not found: add MySQL bin to PATH or set FERRY_MYSQL_BIN
exit /b 1
:mysql_ready
set "MYSQL_BIN=%FERRY_MYSQL_BIN%"
:mysql_ok
set "FERRY_MYSQL_BIN=%MYSQL_BIN%"

python -V >nul 2>&1
if errorlevel 1 (
    echo [ERROR] python not found on PATH. Install Python 3.8+ and add it to PATH.
    exit /b 1
)

powershell -NoProfile -ExecutionPolicy Bypass -Command "try { $r=Invoke-WebRequest -UseBasicParsing -Uri '%FERRY_BASE%/api/auth/csrf' -TimeoutSec 15; if ($r.StatusCode -ne 200) { exit 1 } } catch { Write-Output $_.Exception.Message; exit 1 }" > "%DIR%\probe.log" 2>&1
if errorlevel 1 (
    type "%DIR%\probe.log"
    echo [ERROR] backend /api/auth/csrf is not reachable at %FERRY_BASE%
    exit /b 1
)

echo using DB port %DB_PORT% > "%LOG%"
python -X utf8 "%~dp0verify_m5.py" >> "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
type "%LOG%"
exit /b %CODE%
