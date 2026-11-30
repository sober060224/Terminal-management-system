@echo off
REM M1B real-browser acceptance: admin user list/edit form and three-role profile pages.
REM Usage: verify\verify-m1b-browser.cmd
REM Needs: backend on 8089, database.sql imported, npm install in frontend.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m1b\"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m1b-browser.log"
if not exist "%DIR%" mkdir "%DIR%"
pushd "%~dp0..\frontend"
node e2e\m1b-browser.mjs > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
popd
type "%LOG%"
exit /b %CODE%