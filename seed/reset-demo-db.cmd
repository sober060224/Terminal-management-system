@echo off
REM Reset the shared demo database to a clean seeded baseline.
REM What it does: import database.sql (drops and recreates ferry_system), apply the
REM   module-3 demo seed on top, then print a self-check.
REM Port policy: 3306 is a shared instance and is refused unless BOTH
REM   FERRY_ALLOW_3306=1 and FERRY_VERIFY_DB_OK=1 are set; otherwise 3307.
REM Needs: mysql client (FERRY_MYSQL_BIN, else PATH, else ..\mysql-bin.ps1), DB_PASSWORD.
REM Keep this file ASCII-only and CRLF: cmd.exe reads it as GBK.
setlocal
set "CODE="
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-demo-reset"
set "DIR=%FERRY_ARTIFACTS%"
if not exist "%DIR%" mkdir "%DIR%"
REM %DIR% has no trailing backslash by default, so the separator is spelled out here:
REM without it the log lands next to the folder as dbpractice-demo-resetreset-demo-db.log.
set "LOG=%DIR%\reset-demo-db.log"

REM DB_USERNAME must be resolved before anything prints it, otherwise the INFO line
REM below shows an empty user name.
if not defined DB_USERNAME set "DB_USERNAME=root"
REM DB_PASSWORD may be empty on purpose: start.cmd can bring up a repo-local 3307
REM instance with --initialize-insecure (root with no password). Refusing here would
REM block exactly the setup this script is meant to reset.
if not defined DB_PASSWORD echo [INFO] DB_PASSWORD is not set: connecting as %DB_USERNAME% with an empty password.

:port
REM DB_USERNAME already defaulted above.
REM Same port source as demo-seed.cmd: what start.cmd published, else 3307.
if defined DB_PORT goto :port_given
REM start.cmd writes this file as `>"...\ferry-db.port" echo %DB_PORT%`, which leaves no
REM trailing space. A hand-written `echo 3306 > temporary\ferry-db.port` (the form people
REM type) does leave one before CRLF, and delims= reads the whole line, so DB_PORT would
REM become "3306 " and the guard below (if not "%DB_PORT%"=="3306") would not match: the
REM shared instance would be dropped and reseeded without FERRY_ALLOW_3306 /
REM FERRY_VERIFY_DB_OK. tokens=1 keeps the first token only; an empty or whitespace-only
REM file still leaves DB_PORT undefined, so the 3307 fallback is unchanged.
if exist "%~dp0..\temporary\ferry-db.port" for /f "usebackq tokens=1 delims= " %%i in ("%~dp0..\temporary\ferry-db.port") do set "DB_PORT=%%i"
if defined DB_PORT goto :port_given
set "DB_PORT=3307"
netstat -ano > "%TEMP%\ferry_net.txt"
REM Match any local address (0.0.0.0 / 127.0.0.1 / [::]), not just 0.0.0.0:3306.
findstr /R /C:":3306 .*LISTENING" "%TEMP%\ferry_net.txt" >nul
if errorlevel 1 goto :port_ready
if not "%FERRY_ALLOW_3306%"=="1" goto :skip_3306
if not "%FERRY_VERIFY_DB_OK%"=="1" goto :skip_3306
set "DB_PORT=3306"
goto :port_ready

:skip_3306
echo [INFO] 3306 is listening but FERRY_ALLOW_3306 + FERRY_VERIFY_DB_OK are not both 1; using 3307.
goto :port_ready

:port_given
if not "%DB_PORT%"=="3306" goto :port_ready
if not "%FERRY_ALLOW_3306%"=="1" goto :refuse_3306
if not "%FERRY_VERIFY_DB_OK%"=="1" goto :refuse_3306
goto :port_ready

:refuse_3306
echo [REFUSED] DB_PORT=3306 may be a shared instance.
echo Set FERRY_ALLOW_3306=1 and FERRY_VERIFY_DB_OK=1 to confirm you want to reset it.
exit /b 1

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

REM The password goes through MYSQL_PWD, never -p: an empty password would turn a
REM bare -p into a prompt that then reads the .sql file on stdin as the password.
set "MYSQL_PWD=%DB_PASSWORD%"
set "OPTS=--protocol=TCP -h 127.0.0.1 -P %DB_PORT% -u %DB_USERNAME% --default-character-set=utf8mb4"

echo using port %DB_PORT% > "%LOG%"
"%MYSQL_BIN%" %OPTS% -N -e "SELECT CONCAT('port=', @@port, ' datadir=', @@datadir);" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] cannot connect to MySQL on port %DB_PORT%
    type "%LOG%"
    exit /b 1
)

echo [1/3] importing database.sql (drops and recreates ferry_system) ...
"%MYSQL_BIN%" %OPTS% < "%~dp0..\database.sql" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] database.sql import failed
    type "%LOG%"
    exit /b 1
)

echo [2/3] applying module-3 demo seed ...
REM The seed lives once, at the repo root (demo-seed.cmd reads the same file). A copy
REM under seed\ would drift from it and keep defects fixed downstream.
"%MYSQL_BIN%" %OPTS% < "%~dp0..\demo-seed.sql" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] demo-seed.sql failed
    type "%LOG%"
    exit /b 1
)

echo [3/3] self-check ...
"%MYSQL_BIN%" %OPTS% < "%~dp0self-check.sql" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"

REM self-check.sql only prints actual-vs-expected rows, so the client exit code stays 0
REM even when a count is wrong. self-check-assert.sql returns the number of checks that
REM disagree with their expected value; anything but 0 fails the script.
REM
REM The .sql is fed on stdin, never through -e "source ...": a Windows path carries
REM backslashes (and may carry spaces), which the client would mangle or truncate. stderr
REM goes to the log instead of being discarded, so a real failure is still diagnosable.
set "MISMATCH="
set "ASSERT_OUT=%TEMP%\ferry-self-check-assert.txt"
"%MYSQL_BIN%" %OPTS% -N < "%~dp0self-check-assert.sql" > "%ASSERT_OUT%" 2>> "%LOG%"
if errorlevel 1 (
    echo [ERROR] self-check assertion failed to run, see %LOG%
    set "CODE=1"
    set "MISMATCH=run-failed"
) else for /f "usebackq delims=" %%n in ("%ASSERT_OUT%") do set "MISMATCH=%%n"
if not defined MISMATCH (
    echo [ERROR] self-check assertion could not be evaluated
    set "CODE=1"
) else if not "%MISMATCH%"=="0" (
    echo [ERROR] self-check found %MISMATCH% mismatched item^(s^): see the table above.
    set "CODE=1"
)

type "%LOG%"
if defined CODE exit /b 1
echo [OK] ferry_system on port %DB_PORT% reset to the seeded baseline.
exit /b 0
