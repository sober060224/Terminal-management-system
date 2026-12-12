@echo off
REM M2 API acceptance: routes / ships / schedules admin endpoints (docs/api.md section 8).
REM Assertions live in verify_m2.py (cookie jar + JSON body, CSRF via XSRF-TOKEN header).
REM Usage: verify\verify-m2.cmd
REM Needs: python on PATH, backend reachable at FERRY_BASE (default http://localhost:8089),
REM        database.sql imported. Keep comments ASCII (cmd reads GBK).
REM Log is kept in temporary\dbpractice-m2\ in this repo (git-ignored).
REM FERRY_BASE may override the API base; the reachability probe below follows FERRY_BASE.
setlocal
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m2\"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m2.log"
if not exist "%DIR%" mkdir "%DIR%"

REM Fail fast if the backend is not listening, otherwise every check reports 000.
REM Probe URL is built from FERRY_BASE so a custom base is not misjudged as down.
python -c "import os,sys,urllib.request; b=os.environ.get('FERRY_BASE','http://localhost:8089').rstrip('/'); r=urllib.request.urlopen(b+'/api/auth/csrf', timeout=10); sys.exit(0 if r.status==200 else 1)" 2>>"%LOG%"
if errorlevel 1 (
    echo [ERROR] backend API unreachable at %FERRY_BASE% - is the backend running?
    type "%LOG%"
    exit /b 1
)

python "%~dp0verify_m2.py" > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
type "%LOG%"
exit /b %CODE%
