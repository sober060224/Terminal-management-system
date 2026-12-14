@echo off
REM M1B real-browser acceptance: admin user list/edit form and three-role profile pages.
REM Usage: verify\verify-m1b-browser.cmd
REM Needs: backend on FERRY_BASE (default http://localhost:8089), database.sql imported, npm install
REM        in frontend, "npx playwright install chromium" once, and
REM        "npm run build": the script loads the bundle the backend serves at FERRY_BASE, and
REM        without that build the page is blank ("npm run dev" does not serve 8089). After the build,
REM        rebuild the backend (start.cmd does it, or `mvnw.cmd -B compile`) so target\classes\static
REM        picks the new bundle up; a stale target\classes serves the previous page.
setlocal
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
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
