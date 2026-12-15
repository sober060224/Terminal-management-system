@echo off
REM Upgrade an existing ferry_system database in place (no drop, no re-import).
REM What it does: run seed\migrate-db.sql, which adds route_fare, ship.home_port,
REM   ship_blocked_seat, the unavailable seat status and refreshed seat trigger/views; safe to run repeatedly.
REM Port policy: same as reset-demo-db.cmd (3306 refused unless both flags are set).
REM Needs: mysql client (FERRY_MYSQL_BIN, else PATH, else ..\mysql-bin.ps1), DB_PASSWORD.
REM Keep this file ASCII-only and CRLF: cmd.exe reads it as GBK.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-demo-reset"
set "DIR=%FERRY_ARTIFACTS%"
if not exist "%DIR%" mkdir "%DIR%"
set "LOG=%DIR%\migrate-db.log"

if not defined DB_USERNAME set "DB_USERNAME=root"
if not defined DB_PASSWORD echo [INFO] DB_PASSWORD is not set: connecting as %DB_USERNAME% with an empty password.

:port
if defined DB_PORT goto :port_given
if exist "%~dp0..\temporary\ferry-db.port" for /f "usebackq tokens=1 delims= " %%i in ("%~dp0..\temporary\ferry-db.port") do set "DB_PORT=%%i"
if defined DB_PORT goto :port_given
set "DB_PORT=3307"
netstat -ano > "%TEMP%\ferry_net.txt"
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
echo Set FERRY_ALLOW_3306=1 and FERRY_VERIFY_DB_OK=1 to confirm you want to migrate it.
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

REM The password goes through MYSQL_PWD, never -p.
set "MYSQL_PWD=%DB_PASSWORD%"
set "OPTS=--protocol=TCP -h 127.0.0.1 -P %DB_PORT% -u %DB_USERNAME% --default-character-set=utf8mb4"

echo using port %DB_PORT% > "%LOG%"
"%MYSQL_BIN%" %OPTS% -N -e "SELECT CONCAT('port=', @@port, ' datadir=', @@datadir);" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] cannot connect to MySQL on port %DB_PORT%
    type "%LOG%"
    exit /b 1
)

echo [1/2] applying seed\migrate-db.sql (in-place, no drop) ...
"%MYSQL_BIN%" %OPTS% < "%~dp0migrate-db.sql" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] migrate-db.sql failed
    type "%LOG%"
    exit /b 1
)

echo [2/2] checking schema ...
"%MYSQL_BIN%" %OPTS% -e "SELECT 'route_fare rows' AS item, COUNT(*) AS value FROM ferry_system.route_fare UNION ALL SELECT 'ship.home_port column', COUNT(*) FROM information_schema.columns WHERE table_schema='ferry_system' AND table_name='ship' AND column_name='home_port' UNION ALL SELECT 'ships with empty home_port', COUNT(*) FROM ferry_system.ship WHERE home_port IS NULL OR home_port='';" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] schema check failed
    type "%LOG%"
    exit /b 1
)

type "%LOG%"
echo [OK] ferry_system on port %DB_PORT% migrated in place.
exit /b 0
