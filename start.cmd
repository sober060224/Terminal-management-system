@echo off
REM Start MySQL + backend (8089). Double-click this file.
REM Uses DB_PORT as given, else system MySQL on 3306 if it is up, else the repo-local instance on 3307.
REM mysqld is looked up via FERRY_MYSQL_HOME, then PATH, then the usual install dirs.
REM Keep comments ASCII: cmd.exe reads this file as GBK.
setlocal
REM FERRY_REMEMBER_ME_KEY is required (README: no default, backend refuses to start
REM without it). It signs the Remember-Me cookie, so a value baked into this file
REM would be public to anyone with the repo. The only escape hatch is an explicit
REM FERRY_ALLOW_EPHEMERAL_KEY=1, which generates a random key for this run: tokens
REM then stop working after a restart, and the WARN below says so.
if not defined FERRY_REMEMBER_ME_KEY (
  if not "%FERRY_ALLOW_EPHEMERAL_KEY%"=="1" (
    echo [ERROR] FERRY_REMEMBER_ME_KEY is not set.
    echo Set a stable random value before starting the backend, e.g.
    echo   setx FERRY_REMEMBER_ME_KEY "a-long-random-string"
    echo Or set FERRY_ALLOW_EPHEMERAL_KEY=1 to use a throwaway key for this run only.
    exit /b 1
  )
  for /f "delims=" %%i in ('powershell -NoProfile -Command "[guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')"') do set "FERRY_REMEMBER_ME_KEY=%%i"
  echo [WARN] FERRY_REMEMBER_ME_KEY was not set: using a random key for this run only.
  echo [WARN] Remember-Me tokens will be invalidated when the backend restarts.
)
if not defined DB_USERNAME set "DB_USERNAME=root"
if not defined DB_PASSWORD echo [INFO] DB_PASSWORD is not set: connecting as %DB_USERNAME% with an empty password.
set "CODE=0"
set NETFILE=%TEMP%\ferry_net.txt
netstat -ano > "%NETFILE%"

REM A stale DB_PORT (e.g. an inherited user env var) must not skip the MySQL
REM start: trust it only when something is actually listening on that port.
if defined DB_PORT call :port_up %DB_PORT%
if defined DB_PORT goto :db_ready
set "DB_PORT="
call :port_up 3306
if defined DB_PORT goto :db_ready
call :port_up 3307
if defined DB_PORT goto :db_ready

echo [1/2] starting repo-local MySQL on 3307 ...
if not defined MYSQL_DATA_DIR set "MYSQL_DATA_DIR=%~dp0temporary\mysql-local\data"
REM --console sends the error log to that window only (@@log_error=stderr), so a
REM death leaves no trace; write it to a file in the data dir instead.
set "MYSQL_ERR_LOG=%MYSQL_DATA_DIR%\mysqld-3307.err"
call :find_mysqld
if not defined MYSQLD_BIN goto :nomysql
if not exist "%MYSQL_DATA_DIR%\ibdata1" goto :nodata
start "ferry-mysql" /min "%MYSQLD_BIN%" --datadir="%MYSQL_DATA_DIR%" --port=3307 --mysqlx=OFF --log-error="%MYSQL_ERR_LOG%"
call :wait_port 3307 30
if errorlevel 1 goto :nowait
set "DB_PORT=3307"

:db_ready
echo [1/2] MySQL port = %DB_PORT%
REM Publish the chosen port so demo-seed.cmd and the verify scripts seed the database
REM the backend actually uses (setlocal hides DB_PORT from every other process).
if not exist "%~dp0temporary" mkdir "%~dp0temporary"
>"%~dp0temporary\ferry-db.port" echo %DB_PORT%

cd /d "%~dp0backend"
if errorlevel 1 goto :nodir
REM Always compile: process-resources also re-copies src\main\resources\static into
REM target\classes, so a bundle produced by `npm run build` is actually served. The old
REM "if FerryApplication.class exists, skip" ran stale classes and a stale frontend
REM bundle without any error (P0-08).
echo [2/2] compiling (process-resources re-copies the frontend bundle) ...
call mvnw.cmd -B compile
if errorlevel 1 goto :buildfail
REM Maven copies resources but never deletes files that left the source, so a renamed
REM or deleted asset would keep being served from target\classes\static forever. Mirror the
REM bundle after the compile to drop those leftovers.
if exist "src\main\resources\static\index.html" robocopy "src\main\resources\static" "target\classes\static" /MIR /NFL /NDL /NJH /NJS /NC /NS >nul
if errorlevel 8 (
  echo [ERROR] syncing static to target\classes failed.
  set "CODE=1"
  goto :end
)

:run
netstat -ano > "%NETFILE%"
findstr ":8089 " "%NETFILE%" | findstr "LISTENING" >nul
if not errorlevel 1 goto :already
REM run.cmd needs target\cp.txt; a plain "mvnw compile" leaves classes without it.
if not exist "target\cp.txt" goto :rebuild_cp
REM cp.txt holds this machine's absolute ~/.m2 paths. A copied project, a changed Windows
REM account or a cleaned ~/.m2 leaves them dangling, so check the first entry before trusting it.
for /f "delims=;" %%i in (target\cp.txt) do if not exist "%%i" goto :rebuild_cp
goto :launch
:rebuild_cp
echo [2/2] rebuilding classpath file target\cp.txt ...
del /q "target\cp.txt" "target\run.args" 2>nul
call mvnw.cmd -B dependency:build-classpath -Dmdep.outputFile=target/cp.txt
if errorlevel 1 goto :buildfail
:launch
echo [2/2] starting backend on 8089 ...
call run.cmd
set "CODE=%ERRORLEVEL%"
goto :end
:already
echo [2/2] backend is already listening on 8089: http://localhost:8089/
echo Run stop.cmd first if you want a fresh restart.
set "CODE=0"
goto :end

:find_mysqld
if defined MYSQLD_BIN exit /b 0
if defined FERRY_MYSQL_HOME if exist "%FERRY_MYSQL_HOME%\bin\mysqld.exe" set "MYSQLD_BIN=%FERRY_MYSQL_HOME%\bin\mysqld.exe"
if defined MYSQLD_BIN exit /b 0
for /f "delims=" %%i in ('where mysqld 2^>nul') do if not defined MYSQLD_BIN set "MYSQLD_BIN=%%i"
if defined MYSQLD_BIN exit /b 0
for %%r in ("%ProgramFiles%\MySQL" "%ProgramFiles(x86)%\MySQL") do if exist "%%~r" for /d %%v in ("%%~r\MySQL Server*") do if not defined MYSQLD_BIN if exist "%%~v\bin\mysqld.exe" set "MYSQLD_BIN=%%~v\bin\mysqld.exe"
if defined MYSQLD_BIN exit /b 0
for /f "delims=" %%i in ('powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0mysql-bin.ps1" server 2^>nul') do if not defined MYSQLD_BIN set "MYSQLD_BIN=%%i"
exit /b 0

:port_up
netstat -ano > "%NETFILE%"
findstr ":%1 " "%NETFILE%" | findstr "LISTENING" >nul
if not errorlevel 1 (
  set "DB_PORT=%1"
  exit /b 0
)
set "DB_PORT="
exit /b 1

:wait_port
set "WAIT_PORT=%~1"
set /a WAIT_LEFT=%~2
:wait_loop
netstat -ano > "%NETFILE%"
REM Same wide match as :port_up, so a MySQL bound only to 127.0.0.1 or [::] is not missed.
findstr ":%WAIT_PORT% " "%NETFILE%" | findstr "LISTENING" >nul
if not errorlevel 1 exit /b 0
set /a WAIT_LEFT=%WAIT_LEFT%-1
if %WAIT_LEFT% leq 0 exit /b 1
ping -n 2 127.0.0.1 >nul
goto :wait_loop

:buildfail
echo [ERROR] Maven build failed; fix the error above and rerun.
set "CODE=1"
goto :end

:nomysql
echo [ERROR] mysqld not found. Add MySQL bin to PATH or set FERRY_MYSQL_HOME.
set "CODE=1"
goto :end

:nodata
echo [ERROR] MySQL data dir missing or not initialized: %MYSQL_DATA_DIR%
echo Initialize it once, then rerun this script:
echo   "%MYSQLD_BIN%" --initialize-insecure --datadir="%MYSQL_DATA_DIR%" --console
set "CODE=1"
goto :end

:nowait
echo [ERROR] MySQL on port 3307 did not start listening within 30s.
echo Check the error log (%MYSQL_ERR_LOG%) and the data dir above:
REM Read the path from the environment, not from a quoted literal: a data dir containing a
REM single quote would otherwise terminate the PowerShell string early.
powershell -NoProfile -Command "Get-Content -LiteralPath $env:MYSQL_ERR_LOG -Tail 15" 2>nul
set "CODE=1"
goto :end

:nodir
echo [ERROR] cannot enter backend directory
set "CODE=1"

:end
endlocal & exit /b %CODE%
