@echo off
REM Start MySQL + backend (8089). Double-click this file.
REM Always uses the repo-local MySQL on 3307: it is the only instance that holds the
REM demo data. A MySQL already listening on 3306 is reported, never used.
REM mysqld is looked up via FERRY_MYSQL_HOME, then PATH, then the usual install dirs.
REM Keep comments ASCII: cmd.exe reads this file as GBK.
setlocal
REM Remember-Me signing key: never bake a value into this file. A key committed here
REM would sign every clone's cookie with the same secret, so anyone holding the repo
REM could forge one. FERRY_DEMO_MODE=1 is the explicit demo-only escape hatch.
if not defined FERRY_REMEMBER_ME_KEY (
  if "%FERRY_DEMO_MODE%"=="1" (
    set "FERRY_REMEMBER_ME_KEY=ferry-dev-remember-me-key"
    echo [WARN] FERRY_DEMO_MODE: using the built-in development Remember-Me key.
    echo [WARN] Demo machine only. Never rely on this key anywhere else.
  ) else (
    echo.
    echo ======================================================================
    echo [ERROR] FERRY_REMEMBER_ME_KEY is not set.
    echo [ERROR] The backend refuses to start without a Remember-Me signing key.
    echo [ERROR] Set it once, then double-click start.cmd again:
    echo [ERROR]   setx FERRY_REMEMBER_ME_KEY "a long random value"
    echo [ERROR] For a throwaway demo machine only, FERRY_DEMO_MODE=1 reuses a
    echo [ERROR] built-in development key instead.
    echo ======================================================================
    echo.
    set "CODE=1"
    goto :end
  )
)
if not defined DB_USERNAME set "DB_USERNAME=root"
if not defined DB_PASSWORD echo [INFO] DB_PASSWORD is not set: connecting as %DB_USERNAME% with an empty password.
set "CODE=0"
REM The frontend bundle is gitignored and start.cmd never runs npm (it may not be
REM installed on this machine), so a fresh clone or another machine has none: fail
REM loudly instead of serving a blank page or a stale build.
if not exist "%~dp0backend\src\main\resources\static\index.html" goto :nobundle
set NETFILE=%TEMP%\ferry_net.txt
netstat -ano > "%NETFILE%"

REM The demo data (users, schedules, orders, tickets) lives ONLY in the repo-local
REM instance on 3307 (datadir temporary\mysql-local\data), so 3307 always wins.
REM A MySQL listening on 3306 belongs to somebody else and is empty: report it,
REM never connect the backend to it.
set "ORIG_DB_PORT=%DB_PORT%"
call :foreign_mysql_warning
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
REM The served frontend comes from target\classes\static, which only Maven refreshes
REM on compile. A later `npm run build` rewrites src\main\resources\static alone, so
REM mirror it here on every start, or the app keeps serving the previous (stale) bundle.
call :stale_static_warn
if exist "src\main\resources\static\index.html" robocopy "src\main\resources\static" "target\classes\static" /MIR /NFL /NDL /NJH /NJS /NC /NS >nul
if errorlevel 8 (
  echo [ERROR] syncing static to target\classes failed.
  set "CODE=1"
  goto :end
)
if not exist "target\classes\static\index.html" goto :nomirror

REM Compile on every start: an incremental offline build takes about 20s, while trusting a
REM leftover class file silently runs the previous code whenever backend sources change
REM (e.g. after pulling a branch). FERRY_SKIP_COMPILE=1 freezes the build for a demo.
if "%FERRY_SKIP_COMPILE%"=="1" (
  echo [WARN] FERRY_SKIP_COMPILE=1: running the classes already in target\classes.
  echo [WARN] Unset it after changing backend code, or the old build keeps running.
  goto :run
)
echo [2/2] compiling backend ...
call mvnw.cmd -B -o compile
if errorlevel 1 (
  echo [WARN] offline compile failed, retrying online ...
  call mvnw.cmd -B compile
  if errorlevel 1 goto :buildfail
)
call mvnw.cmd -B -o dependency:build-classpath -Dmdep.outputFile=target/cp.txt

:run
netstat -ano > "%NETFILE%"
findstr ":8089 " "%NETFILE%" | findstr "LISTENING" >nul
if not errorlevel 1 goto :probe_already
REM run.cmd needs target\cp.txt; a plain "mvnw compile" leaves classes without it.
if not exist "target\cp.txt" goto :rebuild_cp
REM cp.txt holds this machine's absolute ~/.m2 paths. A copied project, a changed Windows
REM account or a cleaned ~/.m2 leaves them dangling, so check the first entry before trusting it.
for /f "delims=;" %%i in (target\cp.txt) do if not exist "%%i" goto :rebuild_cp
goto :launch
:rebuild_cp
echo [2/2] rebuilding classpath file target\cp.txt ...
REM Keep the existing cp.txt: run.cmd rewrites target\run.args on every start, but a
REM classpath build that fails (no network) must not leave the offline start path
REM without any cp.txt. Offline first, it works whenever ~/.m2 is warm.
del /q "target\run.args" 2>nul
call mvnw.cmd -B -o dependency:build-classpath -Dmdep.outputFile=target/cp.txt
if not errorlevel 1 goto :launch
echo [WARN] offline classpath build failed, retrying online ...
call mvnw.cmd -B dependency:build-classpath -Dmdep.outputFile=target/cp.txt
if errorlevel 1 goto :buildfail
:launch
echo [2/2] starting backend on 8089 ...
call run.cmd
set "CODE=%ERRORLEVEL%"
goto :end
:probe_already
REM Anything listening on 8089 is not proof it is this backend. /api/auth/csrf needs no
REM session (the endpoint verify\verify-m3.cmd probes), so a 200 identifies our app.
powershell -NoProfile -Command "try { $r = Invoke-WebRequest -UseBasicParsing -Uri 'http://localhost:8089/api/auth/csrf' -TimeoutSec 5; if ($r.StatusCode -eq 200) { exit 0 } else { exit 1 } } catch { exit 1 }" >nul 2>&1
if errorlevel 1 goto :foreign_8089
goto :already

:foreign_8089
echo [ERROR] port 8089 is held by something that is not this backend
set "CODE=1"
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

:foreign_mysql_warning
REM start.cmd no longer honours DB_PORT or 3306, so say so instead of silently
REM pointing the backend at an instance that has no demo data.
if defined ORIG_DB_PORT if not "%ORIG_DB_PORT%"=="3307" echo [INFO] ignoring DB_PORT=%ORIG_DB_PORT%: the demo instance is the repo-local 3307.
netstat -ano > "%NETFILE%"
findstr ":3306 " "%NETFILE%" | findstr "LISTENING" >nul
if errorlevel 1 exit /b 0
echo.
echo ======================================================================
echo [WARN] A MySQL is already listening on port 3306.
echo [WARN] start.cmd does NOT use it. The demo data (users, schedules, orders,
echo [WARN] tickets) exists only in the repo-local instance on port 3307.
echo [WARN] Using 3306 would give an empty database: every login fails and the
echo [WARN] schedule list is empty, which looks like a broken backend.
echo [WARN] Check the next lines: they must print "MySQL port = 3307".
echo [WARN] To silence this warning, stop the MySQL80 service on port 3306.
echo ======================================================================
echo.
exit /b 0

:stale_static_warn
REM The served copy lives in target\classes\static; warn when it is older than the
REM build in src\main\resources\static (the mirror below refreshes it).
powershell -NoProfile -Command "$s=Get-Item -LiteralPath 'src\main\resources\static\index.html' -ErrorAction SilentlyContinue; $t=Get-Item -LiteralPath 'target\classes\static\index.html' -ErrorAction SilentlyContinue; if($s -and (-not $t -or $t.LastWriteTime -lt $s.LastWriteTime)){exit 1}else{exit 0}" >nul 2>&1
if errorlevel 9009 exit /b 0
if errorlevel 1 (
  echo [WARN] target\classes\static is older than src\main\resources\static:
  echo [WARN] the app would serve the previous bundle. Refreshing it now.
)
exit /b 0

:nobundle
echo.
echo ======================================================================
echo [ERROR] Frontend bundle missing:
echo [ERROR]   backend\src\main\resources\static\index.html
echo [ERROR] start.cmd does not build the frontend (npm may not be installed on
echo [ERROR] this machine), so it cannot serve a page without that bundle.
echo [ERROR] Build it once, then double-click start.cmd again:
echo [ERROR]   cd frontend
echo [ERROR]   npm install
echo [ERROR]   npm run build
echo [ERROR] The build writes backend\src\main\resources\static.
echo ======================================================================
set "CODE=1"
goto :end

:nomirror
echo.
echo [ERROR] backend\target\classes\static\index.html is missing after the mirror.
echo [ERROR] The app would serve a blank page. Delete backend\target and rerun
echo [ERROR] start.cmd, or run "mvnw.cmd -B -o compile" in backend once.
set "CODE=1"
goto :end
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
