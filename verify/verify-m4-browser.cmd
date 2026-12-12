@echo off
REM M4 real-browser acceptance: create fixture, run Edge/Chromium headless, always clean up.
REM Keep this file 100%% ASCII. Credentials stay in process environment only.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m4"
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
if not defined DB_USERNAME set "DB_USERNAME=root"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m4-browser.log"
set "FIXTURE=%DIR%\fixture.json"
set "FIXERR=%DIR%\fixture.err"
if not exist "%DIR%" mkdir "%DIR%"
if exist "%FIXTURE%" del /q "%FIXTURE%"
if exist "%FIXERR%" del /q "%FIXERR%"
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

python -X utf8 "%~dp0m4_fixture.py" > "%FIXTURE%" 2>"%FIXERR%"
if errorlevel 1 (
    type "%FIXERR%"
    echo [ERROR] M4 fixture failed
    exit /b 1
)

set "FERRY_FIXTURE=%FIXTURE%"
set "FERRY_ARTIFACTS=%DIR%"
pushd "%~dp0..\frontend"
node e2e\m4-browser.mjs > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
popd

python -X utf8 "%~dp0m4_fixture.py" --cleanup "%FIXTURE%" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] M4 fixture cleanup failed, see %LOG%
    echo [ERROR] M4 fixture cleanup failed >> "%LOG%"
    if "%CODE%"=="0" set "CODE=1"
)
type "%LOG%"
if "%CODE%"=="0" exit /b 0
exit /b %CODE%
