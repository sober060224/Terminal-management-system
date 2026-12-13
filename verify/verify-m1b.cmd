@echo off
REM M1B API acceptance: user management, profile, password reset and session invalidation.
REM Usage: verify\verify-m1b.cmd
REM Needs: python on PATH, backend on 8089, a database imported from database.sql.
REM Keep comments ASCII: cmd.exe reads this file as GBK.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m1b\"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%verify-m1b.log"
if not exist "%DIR%" mkdir "%DIR%"
python "%~dp0verify_m1b.py" > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
type "%LOG%"
exit /b %CODE%