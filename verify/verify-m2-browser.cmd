@echo off
REM M2 real-browser acceptance: admin opens /admin/routes, /admin/ships, /admin/schedules,
REM then one schedule detail page (/admin/schedules/<id>): title, fields, seat map.
REM Checks page titles, table rendering, detail fields non-empty, no JS errors, no HTTP >= 400.
REM Chrome: FERRY_CHROME override, else Playwright's bundled Chromium.
REM Usage: verify\verify-m2-browser.cmd
REM Needs: backend reachable at FERRY_BASE (default http://localhost:8089), database.sql
REM        imported, npm install in frontend, "npx playwright install chromium" once, node on PATH,
REM        and "npm run build": the script loads the bundle the backend serves at FERRY_BASE, and
REM        without that build the page is blank ("npm run dev" does not serve 8089).
REM Keep comments ASCII (cmd reads GBK). Log kept in temporary\dbpractice-m2\.
setlocal
if not defined FERRY_ARTIFACTS set "FERRY_ARTIFACTS=%~dp0..\temporary\dbpractice-m2\"
set "DIR=%FERRY_ARTIFACTS%"
set "LOG=%DIR%\verify-m2-browser.log"
if not exist "%DIR%" mkdir "%DIR%"
pushd "%~dp0..\frontend"
node e2e\m2-browser.mjs > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
popd
type "%LOG%"
exit /b %CODE%
