@echo off
REM Usage: demo-seed.cmd [YYYY-MM-DD [HH:MM]]   (demo date, optional demo time)
REM   no args  = seed for today, now (old behaviour)
REM   2026-12-17 09:00 = anchor the whole demo set to that date/time, so data seeded today stays usable then
REM Near-departure targets are only "near" around the anchored date/time; re-run on the day to refresh them.
REM Seed module-3 demo data into the database the backend actually uses.
REM Run while MySQL is up (start.cmd starts it). Re-runnable: no duplicate rows.
REM Port: DB_PORT, else the port start.cmd published in temporary\ferry-db.port, else 3307.
REM Password goes through MYSQL_PWD, never -p: an empty password would turn a bare -p into a
REM prompt that then reads the .sql file on stdin as the password.
REM Keep comments ASCII: cmd.exe reads this file as GBK.
setlocal
if not defined DB_PORT if exist "%~dp0temporary\ferry-db.port" for /f "usebackq delims=" %%i in ("%~dp0temporary\ferry-db.port") do set "DB_PORT=%%i"
if not defined DB_PORT set "DB_PORT=3307"
if not defined DB_USERNAME set "DB_USERNAME=root"
set "MYSQL_PWD=%DB_PASSWORD%"
if not defined MYSQL_BIN for /f "delims=" %%i in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0mysql-bin.ps1" client 2^>nul') do set "MYSQL_BIN=%%i"
if not defined MYSQL_BIN for /f "delims=" %%i in ('where mysql 2^>nul') do set "MYSQL_BIN=%%i"
if not defined MYSQL_BIN goto :nomysql
"%MYSQL_BIN%" --protocol=TCP -h127.0.0.1 -P%DB_PORT% -u%DB_USERNAME% --default-character-set=utf8mb4 --init-command="SET @demo_day=IF('%~1'='',NULL,'%~1'), @demo_time=IF('%~2'='',NULL,'%~2')" < "%~dp0demo-seed.sql"
if errorlevel 1 goto :fail
echo [OK] module-3 demo data seeded on port %DB_PORT% (demo date: %~1 %~2). Open http://localhost:8089/
goto :end
:nomysql
echo [ERROR] mysql client not found. Set MYSQL_BIN or add MySQL bin to PATH.
exit /b 1
:fail
echo [ERROR] seeding failed. Is MySQL on port %DB_PORT% running? Run start.cmd first.
exit /b 1
:end
endlocal
