@echo off
REM M3 API acceptance: seed relative-time schedules, then run Python assertions.
REM Port policy: DB_PORT wins, else the port start.cmd published in temporary\ferry-db.port,
REM   else 3307. No 3306 gate here: this script only adds seed rows to ferry_system, and it
REM   MUST hit the same database as the backend or the assertions are meaningless.
REM Needs: mysql client, MySQL on DB_PORT, the backend on FERRY_BASE (default http://localhost:8089)
REM   using the SAME database, and python 3.8+ on PATH.
REM Password: DB_PASSWORD, empty is allowed and is passed through MYSQL_PWD (never -p).
REM Usage: verify\verify-m3.cmd ; log saved to temporary\dbpractice-m3\ in this repo (git-ignored).
REM Keep comments ASCII: cmd.exe reads this file as GBK.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m3"
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
set "CODE="
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%FERRY_ARTIFACTS%\verify-m3.log"
if not exist "%DIR%" mkdir "%DIR%"
if not defined DB_USERNAME set "DB_USERNAME=root"

set "MYSQL_PWD=%DB_PASSWORD%"

:port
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

REM Fail once here instead of five times with a cryptic "python is not recognized".
python -V >nul 2>&1
if errorlevel 1 (
    echo [ERROR] python not found on PATH. Install Python 3.8+ and add it to PATH.
    exit /b 1
)

set "OPTS=--protocol=TCP -h 127.0.0.1 -P %DB_PORT% -u %DB_USERNAME% --default-character-set=utf8mb4"

echo using port %DB_PORT% > "%LOG%"
"%MYSQL_BIN%" %OPTS% < "%~dp0m3-seed.sql" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
if defined CODE goto :report
REM The cleanup below deletes schedule rows on route 1 / ship 1 priced 88.88 / 99.99 /
REM 100.00 / 120.00 / 130.00 that no order or ticket references. Those prices are this
REM script's own markers, but if start.cmd reused a shared 3306 instance that already
REM held hand-made schedules at the same prices, they would be deleted too. Run the
REM acceptance script against the repo-local 3307 instance, not a shared database.

REM The departed schedule never appears in /api/schedules, so the seed tags it with price 99.99.
set "FERRY_PAST_SCHEDULE_ID="
REM for /f cannot carry a quoted executable path, so dump the id to a file and read it back.
"%MYSQL_BIN%" %OPTS% -N -s -e "USE ferry_system; SELECT id FROM schedule WHERE route_id=1 AND price=99.99 ORDER BY id DESC LIMIT 1;" > "%TEMP%\ferry_past_id.txt" 2>>"%LOG%"
set /p FERRY_PAST_SCHEDULE_ID=<"%TEMP%\ferry_past_id.txt"
if not defined FERRY_PAST_SCHEDULE_ID (
    echo [ERROR] seeded departed schedule not found; is the backend using this database?
    set "CODE=1"
    goto :report
)
REM verify_m3.py does int() on this; an error message from mysql would raise ValueError there.
findstr /r "^[0-9][0-9]*$" < "%TEMP%\ferry_past_id.txt" >nul
if errorlevel 1 (
    echo [ERROR] could not read the departed schedule id; see the log.
    set "CODE=1"
    goto :report
)

REM Same-instance proof (audit): seed writes a schedule whose only purpose is the 99.99 price tag
REM and whose depart time is one hour in the past. verify_m3.py logs in and reads /api/schedules
REM through the backend; if the backend were pointed at another database, [3] (departed-schedule
REM refund refusal) would fail because the departed schedule would not exist for it.
REM Before that, prove the backend is actually up: /api/auth/csrf needs no session.
python -c "import os,sys,urllib.request; b=os.environ.get('FERRY_BASE','http://localhost:8089').rstrip('/'); r=urllib.request.urlopen(b+'/api/auth/csrf', timeout=10); sys.exit(0 if r.status==200 else 1)" 2>>"%LOG%"
if errorlevel 1 (
    echo [ERROR] backend API unreachable at %FERRY_BASE% - is the backend running?
    set "CODE=1"
    goto :report
)

python "%~dp0verify_m3.py" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
if defined CODE goto :report
python "%~dp0concurrency_refund_m3.py" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
if defined CODE goto :report
python "%~dp0concurrency_cross_schedule_m3.py" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
if defined CODE goto :report
REM Refund fee second-level boundary: 2:00:01 / 2:00:00 / 1:59:59 against a real HTTP call.
python "%~dp0fare_boundary_m3.py" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
if defined CODE goto :report
"%MYSQL_BIN%" %OPTS% < "%~dp0m3_view_check.sql" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
REM Leak counters: printed once per run; compare the numbers across two verify-m3 runs by eye
REM (seeded rows excepted). The script does not diff them itself.
"%MYSQL_BIN%" %OPTS% < "%~dp0m3_leak_check.sql" >> "%LOG%" 2>&1

:report
REM Runs on the failure path too: a failed run used to leave its 6 seed schedules (192 seats) behind
REM forever, because every "goto :report" above skipped the old cleanup block.
REM m3-seed.sql adds 6 schedules (32 seats each) per run; the price tags are the marker. Drop the
REM schedules no order or ticket points at (a row still referenced stays; FK forbids deleting it).
"%MYSQL_BIN%" %OPTS% -e "USE ferry_system; DELETE st FROM seat st JOIN schedule s ON s.id=st.schedule_id WHERE s.route_id=1 AND s.ship_id=1 AND s.price IN (88.88,99.99,100.00,120.00,130.00) AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.schedule_id=s.id) AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.schedule_id=s.id); DELETE FROM schedule s WHERE s.route_id=1 AND s.ship_id=1 AND s.price IN (88.88,99.99,100.00,120.00,130.00) AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.schedule_id=s.id) AND NOT EXISTS (SELECT 1 FROM ticket t WHERE t.schedule_id=s.id);" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"
type "%LOG%"
if defined CODE exit /b 1
exit /b 0
