@echo off
REM M3 real-browser acceptance: build a fresh paid order via the fixture, then drive the UI.
REM Chrome: FERRY_CHROME override, else Playwright's bundled Chromium.
REM Keep comments ASCII (cmd reads GBK).
REM Usage: verify/verify-m3-browser.cmd
REM Needs: backend on FERRY_BASE (default http://localhost:8089), database.sql imported,
REM        npm install in frontend, "npx playwright install chromium" once, python on PATH,
REM        a mysql client for the fixture cleanup, and "npm run build" first: the script loads
REM        the bundle the backend serves at FERRY_BASE, and without it the page is blank.
REM        After that build, rebuild the backend too (start.cmd does it, or `mvnw.cmd -B compile`),
REM        or target\classes\static keeps serving the previous bundle.
REM        DB_PASSWORD may be empty.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m3"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%FERRY_ARTIFACTS%\verify-m3-browser.log"
set "FIXTURE=%DIR%\fixture.json"
if not exist "%DIR%" mkdir "%DIR%"

if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
if not defined DB_USERNAME set "DB_USERNAME=root"
set "MYSQL_PWD=%DB_PASSWORD%"
if not defined DB_PORT if exist "%~dp0..\temporary\ferry-db.port" for /f "usebackq delims=" %%i in ("%~dp0..\temporary\ferry-db.port") do set "DB_PORT=%%i"
if not defined DB_PORT set "DB_PORT=3307"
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

REM 1) Build a fresh paid order + rebook target, save JSON for the browser script.
python "%~dp0m3_fixture.py" > "%FIXTURE%" 2>"%DIR%\fixture.err"
if errorlevel 1 (
    type "%DIR%\fixture.err"
    echo [ERROR] fixture failed, see %FIXTURE%
    exit /b 1
)

REM 2) Drive the browser with the fixture's account and order.
pushd "%~dp0..\frontend"
set "FERRY_FIXTURE=%FIXTURE%"
node e2e\m3-browser.mjs > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
popd
type "%LOG%"

REM The browser script refunds one ticket and rebooks the other, so the database
REM keeps one valid ticket plus two test accounts. Running the suite twice would
REM make the leak counters grow, so clean up right after (P2-7).
python "%~dp0m3_fixture.py" --cleanup "%FIXTURE%" >> "%LOG%" 2>&1
if errorlevel 1 goto :cleanup_failed
exit /b %CODE%
:cleanup_failed
echo [ERROR] fixture cleanup failed, see %LOG%
REM Leave an already non-zero CODE alone: the browser run failed for its own reason.
if "%CODE%"=="0" set "CODE=1"
exit /b %CODE%
