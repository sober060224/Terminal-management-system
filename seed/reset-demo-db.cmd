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
set "LOG=%DIR%reset-demo-db.log"

if defined DB_PASSWORD goto :port
echo [ERROR] DB_PASSWORD is not set. Set it as an environment variable and retry.
exit /b 1

:port
if defined DB_PORT goto :port_given
set "DB_PORT=3307"
netstat -ano > "%TEMP%\ferry_net.txt"
findstr "0.0.0.0:3306 " "%TEMP%\ferry_net.txt" | findstr "LISTENING" >nul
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
set "OPTS=--protocol=TCP -h 127.0.0.1 -P %DB_PORT% -u root --default-character-set=utf8mb4"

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
"%MYSQL_BIN%" %OPTS% < "%~dp0demo-seed.sql" >> "%LOG%" 2>&1
if errorlevel 1 (
    echo [ERROR] demo-seed.sql failed
    type "%LOG%"
    exit /b 1
)

echo [3/3] self-check ...
"%MYSQL_BIN%" %OPTS% < "%~dp0self-check.sql" >> "%LOG%" 2>&1
if errorlevel 1 set "CODE=1"

type "%LOG%"
if defined CODE exit /b 1
echo [OK] ferry_system on port %DB_PORT% reset to the seeded baseline.
exit /b 0
