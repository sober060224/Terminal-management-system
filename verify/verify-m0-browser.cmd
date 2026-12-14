@echo off
REM M0 real-browser acceptance with local Chrome (override via CHROME_PATH).
REM Covers three-role landing plus logout-then-login. Keep comments ASCII (cmd reads GBK).
REM Usage: verify/verify-m0-browser.cmd
REM Needs: backend on FERRY_BASE (default http://localhost:8089), database.sql imported, npm install
REM        in frontend, "npx playwright install chromium" once, and
REM        "npm run build": the script loads the bundle the backend serves at FERRY_BASE, and
REM        without that build the page is blank ("npm run dev" does not serve 8089). After the build,
REM        rebuild the backend (start.cmd does it, or `mvnw.cmd -B compile`) so target\classes\static
REM        picks the new bundle up; a stale target\classes serves the previous page.
setlocal
if not defined FERRY_BASE set "FERRY_BASE=http://localhost:8089"
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m0\"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m0-browser.log"
if not exist "%DIR%" mkdir "%DIR%"
pushd "%~dp0..\frontend"
node e2e\m0-browser.mjs > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
popd
type "%LOG%"
exit /b %CODE%
