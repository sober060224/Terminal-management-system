@echo off
REM ====================================================================
REM  prepare-defense.cmd   答辩前一键检查
REM
REM  怎么用：
REM    双击本文件，或者在命令行里运行 prepare-defense.cmd
REM    需要重新编译后端时：prepare-defense.cmd /rebuild
REM
REM  本脚本的规矩：
REM    - 数据库只读：只发 SELECT 查询，并且把这一个连接设成只读。
REM    - 不提交、不暂存、不推送、不切换分支，也不联网。
REM    - 不结束任何进程，不停任何服务，也不会替你启动数据库。
REM    - 不打印数据库密码；密码只从环境变量 DB_PASSWORD 读取。
REM    - 不会运行任何导入数据或重置数据的脚本。
REM
REM  本文件必须是 GBK 编码：中文 Windows 的 cmd 用的是代码页 936。
REM ====================================================================
setlocal
REM 强制用 936 代码页，窗口就算继承了别的代码页，中文也不会乱码。
chcp 936 >nul 2>&1
cd /d "%~dp0"

set "DO_BACKEND=0"
:parseargs
if "%~1"=="" goto :parsed
if /i "%~1"=="/rebuild" set "DO_BACKEND=1"
if /i not "%~1"=="/rebuild" goto :badarg
shift
goto :parseargs
:parsed

set "BLOCKER="
set "WORK=%TEMP%\prepare-defense"
if not exist "%WORK%" mkdir "%WORK%"

if not defined DB_USERNAME set "DB_USERNAME=root"
if not defined FERRY_MYSQL_HOME set "FERRY_MYSQL_HOME=D:\AAA_Software\MySQL\MySQL Server 8.0"
set "MYSQL_BIN=%FERRY_MYSQL_HOME%\bin\mysql.exe"

echo.
echo ====================================================================
echo   答辩前检查：共 8 步，每一步都会先说要做什么，再告诉你结果
echo ====================================================================

REM ---------------------------------------------------------------- 第 1 步
echo.
echo ---------- 第 1 步 / 共 8 步：现在在哪个版本上 ----------
echo   这一步只读，不会改任何东西。
set "BRANCH="
set "HEADID="
for /f "usebackq delims=" %%v in (`git --no-optional-locks rev-parse --abbrev-ref HEAD 2^>nul`) do set "BRANCH=%%v"
for /f "usebackq delims=" %%v in (`git --no-optional-locks rev-parse --short HEAD 2^>nul`) do set "HEADID=%%v"
if not defined BRANCH (
  echo 【失败】没有找到 git，所以看不到分支和提交号。
  echo         怎么办：不影响答辩，后面的步骤照常进行。
  goto :step2
)
git --no-optional-locks status --porcelain > "%WORK%\git-status.txt" 2>nul
set "NCHG=0"
for /f "usebackq delims=" %%v in ("%WORK%\git-status.txt") do set /a NCHG+=1
echo   当前分支：%BRANCH%
echo   当前提交：%HEADID%
if %NCHG%==0 (
  echo   工作区：干净，没有未提交的改动
) else (
  echo   工作区：有 %NCHG% 处未提交的改动，明细如下，M 表示改过没提交，?? 表示新文件
  type "%WORK%\git-status.txt"
  echo   说明：prepare-defense.cmd 和 prepare-defense-README.md 是新加的文件，
  echo         所以会出现在上面；.gitignore 那一行是它自己的改动，本脚本不动它。
  echo         要不要提交由你决定，本脚本不会替你提交、暂存或切换分支。
)
echo 【通过】第 1 步

REM ---------------------------------------------------------------- 第 2 步
:step2
echo.
echo ---------- 第 2 步 / 共 8 步：检查 node、npm、JDK ----------
echo   缺任何一个，后端或前端就跑不起来，所以缺了就在这里停下。
where node >nul 2>&1
if errorlevel 1 (
  echo 【失败】没有找到 node。
  echo         这是什么意思：前端打包要用 node，没有它第 4 步做不了。
  echo         怎么办：装好 node 以后重新运行本脚本。
  set "BLOCKER=缺少 node"
  goto :stopped
)
for /f "usebackq delims=" %%v in (`node -v 2^>nul`) do set "NODE_V=%%v"
echo 【通过】node %NODE_V%
where npm >nul 2>&1
if errorlevel 1 (
  echo 【失败】没有找到 npm。
  echo         这是什么意思：前端打包要用 npm，没有它第 4 步做不了。
  echo         怎么办：装好 npm 以后重新运行本脚本。
  set "BLOCKER=缺少 npm"
  goto :stopped
)
for /f "usebackq delims=" %%v in (`npm -v 2^>nul`) do set "NPM_V=%%v"
echo 【通过】npm %NPM_V%
where java >nul 2>&1
if errorlevel 1 (
  echo 【失败】没有找到 JDK。
  echo         这是什么意思：后端启动要用 JDK，没有它 start.cmd 起不来。
  echo         怎么办：装好 JDK 以后重新运行本脚本。
  set "BLOCKER=缺少 JDK"
  goto :stopped
)
java -version > "%WORK%\java.txt" 2>&1
set "JAVA_V="
for /f "usebackq delims=" %%v in ("%WORK%\java.txt") do if not defined JAVA_V set "JAVA_V=%%v"
echo 【通过】JDK  %JAVA_V%
echo 【通过】第 2 步

REM ---------------------------------------------------------------- 第 3 步
:step3
echo.
echo ---------- 第 3 步 / 共 8 步：检查数据库里的演示数据 ----------
echo   只读查询：只发 SELECT，并且把这一个连接设成只读，不会写任何数据。
netstat -ano > "%WORK%\net.txt" 2>nul
findstr /c:":3307 " "%WORK%\net.txt" | findstr /c:"LISTENING" >nul 2>&1
if errorlevel 1 (
  echo 【失败】本机 3307 端口上没有 MySQL 在运行，所以查不了数据。
  echo         这是什么意思：数据库没启动，演示数据现在没法确认。
  echo         怎么办：本脚本不会替你启动数据库；答辩当天双击 start.cmd 会启动它。
  set "BLOCKER=MySQL 没有运行，先启动数据库再运行本脚本"
  goto :stopped
)
if not exist "%MYSQL_BIN%" (
  echo 【失败】找不到 mysql 命令行工具。
  echo         这是什么意思：没有它就连不上数据库。
  echo         怎么办：确认 FERRY_MYSQL_HOME 指向 MySQL 的安装目录。
  set "BLOCKER=找不到 mysql 命令行工具"
  goto :stopped
)
if not defined DB_PASSWORD (
  echo 【失败】这个窗口里没有 DB_PASSWORD 环境变量，连不上数据库。
  echo         这是什么意思：密码只从环境变量读，本脚本不会把它写进文件。
  echo         怎么办：把密码设成 Windows 的用户环境变量，然后开一个新窗口再运行本脚本。
  echo               一、在开始菜单里搜索 环境变量，在 用户变量 里新建 DB_PASSWORD，值填数据库密码；
  echo               二、或者在命令行里运行 setx DB_PASSWORD 你的密码（密码会显示在屏幕上，注意旁边没人看）。
  echo               设完必须关掉这个窗口、重新双击本脚本，旧窗口读不到新设的变量。
  set "BLOCKER=当前窗口里没有 DB_PASSWORD 环境变量"
  goto :stopped
)
> "%WORK%\q.sql" echo SELECT CONCAT(
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM schedule),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM schedule WHERE DATE(depart_time)='2026-12-17'),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM orders),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM ticket),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM orders o JOIN schedule s ON s.id=o.schedule_id WHERE DATE(s.depart_time)='2026-12-17'),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM ticket t JOIN schedule s ON s.id=t.schedule_id WHERE DATE(s.depart_time)='2026-12-17'),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo (SELECT COUNT(*) FROM ticket t JOIN schedule s ON s.id=t.schedule_id WHERE t.status=_utf8mb4 X'E5B7B2E694AFE4BB98' AND s.status=_utf8mb4 X'E594AEE7A5A8E4B8AD' AND s.depart_time ^> NOW^(^)),
>>"%WORK%\q.sql" echo '^|',
>>"%WORK%\q.sql" echo IFNULL^(^(SELECT CONCAT^(o.id,'/',t.id,'/',s.id,'/',t.seat_id,'/',s.depart_time,'/',t.price^) FROM ticket t JOIN orders o ON o.id=t.order_id JOIN schedule s ON s.id=t.schedule_id WHERE t.status=_utf8mb4 X'E5B7B2E694AFE4BB98' AND s.status=_utf8mb4 X'E594AEE7A5A8E4B8AD' AND s.depart_time ^> NOW^(^) ORDER BY s.depart_time DESC LIMIT 1^),'NONE'^)
>>"%WORK%\q.sql" echo )
>>"%WORK%\q.sql" echo ;
set "MYSQL_PWD=%DB_PASSWORD%"
"%MYSQL_BIN%" -h 127.0.0.1 -P 3307 -u "%DB_USERNAME%" -D ferry_system -N -B --connect-timeout=5 --default-character-set=utf8mb4 --init-command="SET SESSION transaction_read_only=1" < "%WORK%\q.sql" > "%WORK%\db.txt" 2> "%WORK%\db-err.txt"
set "QRC=%ERRORLEVEL%"
set "MYSQL_PWD="
if not "%QRC%"=="0" (
  echo 【失败】数据库查询没有成功。
  echo         这是什么意思：多半是密码不对，或者库里没有 ferry_system 这个库。
  echo         怎么办：确认 DB_PASSWORD 是这个数据库的密码；细节在 %WORK%\db-err.txt
  set "BLOCKER=数据库查询失败，先确认密码和 ferry_system 库"
  goto :stopped
)
set "N_ALL="
for /f "usebackq tokens=1-8 delims=|" %%a in ("%WORK%\db.txt") do (
  set "N_ALL=%%a"
  set "N_DAY=%%b"
  set "N_ORD=%%c"
  set "N_TKT=%%d"
  set "N_ORD17=%%e"
  set "N_TKT17=%%f"
  set "N_USABLE=%%g"
  set "PRESET=%%h"
)
if not defined N_ALL (
  echo 【失败】数据库没有返回数据。
  echo         这是什么意思：查询本身跑通了，但一行结果都没有。
  echo         怎么办：细节在 %WORK%\db-err.txt
  set "BLOCKER=数据库没有返回数据"
  goto :stopped
)
echo   班次总数：%N_ALL%
echo   2026-12-17 当天的班次：%N_DAY% 个，演示用的整点班次表应该是 31 个
echo   订单总数：%N_ORD%，其中 2026-12-17 当天的订单 %N_ORD17% 笔，应该是 0
echo   船票总数：%N_TKT%，其中 2026-12-17 当天的船票 %N_TKT17% 张，应该是 0
if "%N_USABLE%"=="0" (
  echo   可以演示全额退票的已支付船票：没有找到
) else (
  echo   可以演示全额退票的已支付船票：%N_USABLE% 张，其中一张是
  echo     %PRESET%
  echo     上面这一行依次是：订单号/船票号/班次号/座位号/发船时间/票价
)
if not "%N_DAY%"=="31" (
  echo 【失败】2026-12-17 当天不是 31 个班次。
  echo         这是什么意思：演示要用的整点班次表不完整。
  echo         怎么办：答辩前要补齐这一天的班次，本脚本不会替你改数据。
  if not defined BLOCKER set "BLOCKER=2026-12-17 当天不是 31 个班次"
  goto :step4
)
if "%N_USABLE%"=="0" (
  echo 【失败】库里没有已支付、班次又还没发船的船票。
  echo         这是什么意思：全额退票那一段没法演示。
  echo         怎么办：答辩前要准备一张这样的船票，本脚本不会替你改数据。
  if not defined BLOCKER set "BLOCKER=库里没有可用于退票演示的已支付船票"
  goto :step4
)
if not "%N_ORD17%"=="0" (
  echo   提示：2026-12-17 当天已经有 %N_ORD17% 笔订单，应该是 0。
  echo         如果是你自己彩排时下的单，不用管；本脚本不会因此判失败，也不会动数据。
)
if not "%N_TKT17%"=="0" (
  echo   提示：2026-12-17 当天已经有 %N_TKT17% 张船票，应该是 0。
  echo         如果是你自己彩排时下的单，不用管；本脚本不会因此判失败，也不会动数据。
)
echo 【通过】第 3 步

REM ---------------------------------------------------------------- 第 4 步
:step4
echo.
echo ---------- 第 4 步 / 共 8 步：前端页面要不要重新打包 ----------
echo   只有源码比已打包的页面新时才会打包，已经是最新的就直接跳过。
powershell -NoProfile -ExecutionPolicy Bypass -Command "$s=(Get-ChildItem -Recurse -File -Path 'frontend/src' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1).LastWriteTime; $b=(Get-ChildItem -Recurse -File -Path 'backend/src/main/resources/static' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 1).LastWriteTime; if($null -eq $s){'NOSRC|NONE|NONE'}elseif($null -eq $b){'STALE|' + $s.ToString('yyyy-MM-dd HH:mm') + '|NONE'}elseif($s -gt $b){'STALE|' + $s.ToString('yyyy-MM-dd HH:mm') + '|' + $b.ToString('yyyy-MM-dd HH:mm')}else{'FRESH|' + $s.ToString('yyyy-MM-dd HH:mm') + '|' + $b.ToString('yyyy-MM-dd HH:mm')}" > "%WORK%\mtime.txt" 2>nul
set "DEC="
for /f "usebackq tokens=1,2,3 delims=|" %%a in ("%WORK%\mtime.txt") do (
  set "DEC=%%a"
  set "SRC_T=%%b"
  set "BUN_T=%%c"
)
if not defined DEC (
  echo 【失败】比较源码和页面的时间时出错了。
  echo         这是什么意思：判断不出要不要重新打包，所以这次没有打包。
  echo         怎么办：确认 PowerShell 能用，然后重新运行本脚本。
  if not defined BLOCKER set "BLOCKER=判断不出前端要不要重新打包"
  goto :step5
)
if "%DEC%"=="NOSRC" (
  echo 【失败】找不到 frontend\src 这个目录。
  echo         这是什么意思：前端源码不在预期位置，所以没法打包。
  echo         怎么办：确认本脚本是从项目根目录运行的。
  if not defined BLOCKER set "BLOCKER=找不到前端源码目录 frontend\src"
  goto :step5
)
echo   前端源码最后一次改动：%SRC_T%
if "%BUN_T%"=="NONE" (
  echo   已打包的页面：现在不存在，所以必须打包一次
) else (
  echo   已打包页面最后一次生成：%BUN_T%
)
if "%DEC%"=="FRESH" (
  echo   已打包的页面比源码新，这次不用重新打包。
  echo 【通过】第 4 步
  goto :step5
)
echo   源码比已打包的页面新，现在重新打包，这一步要等一两分钟。
echo   打包前先把现有页面备份到 %WORK%\static-backup，打包失败就原样恢复。
robocopy "backend\src\main\resources\static" "%WORK%\static-backup" /MIR /NFL /NDL /NJH /NJS /NC /NS >nul
dir /b "backend\src\main\resources\static\assets" > "%WORK%\assets-before.txt" 2>nul
pushd frontend
call npm run build > "%WORK%\npm-build.log" 2>&1
set "BUILD_RC=%ERRORLEVEL%"
popd
if not "%BUILD_RC%"=="0" goto :buildfail
if not exist "backend\src\main\resources\static\index.html" goto :buildfail
echo   打包成功，页面已经重新生成。
dir /b "backend\src\main\resources\static\assets" > "%WORK%\assets-after.txt" 2>nul
powershell -NoProfile -ExecutionPolicy Bypass -Command "$o=@(Get-Content '%WORK%\assets-before.txt' -ErrorAction SilentlyContinue); $n=@(Get-Content '%WORK%\assets-after.txt' -ErrorAction SilentlyContinue); $d=@($n | Where-Object { $o -notcontains $_ }); if($d.Count -gt 0){ $d -join [char]10 } else { 'NONE' }" > "%WORK%\assets-new.txt" 2>nul
set "NEWNAME="
for /f "usebackq delims=" %%v in ("%WORK%\assets-new.txt") do (
  if not defined NEWNAME (
    set "NEWNAME=%%v"
  ) else (
    echo     %%v
  )
)
if not defined NEWNAME (
  echo   没有读到打包后的文件名单，没法列出新文件。
) else if "%NEWNAME%"=="NONE" (
  echo   新出现的页面文件：没有，文件名单和打包前一样，说明页面内容没有变化。
) else (
  echo   新出现的页面文件：%NEWNAME%
)
echo 【通过】第 4 步
goto :step5

:buildfail
if exist "%WORK%\static-backup\index.html" (
  robocopy "%WORK%\static-backup" "backend\src\main\resources\static" /MIR /NFL /NDL /NJH /NJS /NC /NS >nul
  echo 【失败】前端打包没有成功。
  echo         原来的页面已经恢复回去，所以 start.cmd 仍然能启动，只是页面还是旧的。
  echo         怎么办：打开 %WORK%\npm-build.log 看最后几行，修好以后重新运行本脚本。
) else (
  echo 【失败】前端打包没有成功，而且旧页面也没能备份下来。
  echo         怎么办：页面现在是缺的，答辩前必须重新打包成功一次；
  echo         先看 %WORK%\npm-build.log 里最后几行的报错。
)
if not defined BLOCKER set "BLOCKER=前端打包失败，页面还是旧的"
goto :step5

REM ---------------------------------------------------------------- 第 5 步
:step5
echo.
echo ---------- 第 5 步 / 共 8 步：把页面同步给后端 ----------
echo   做法和 start.cmd 完全一样：把 backend\src\main\resources\static 整个同步到
echo   backend\target\classes\static，这样后端启动后提供的就是这份页面。
netstat -ano > "%WORK%\net.txt" 2>nul
findstr /c:":8089 " "%WORK%\net.txt" | findstr /c:"LISTENING" >nul 2>&1
if not errorlevel 1 (
  echo   提示：8089 端口上已经有后端在运行。本脚本不会结束它，
  echo         同步过去的页面要等后端重新启动，也就是双击 start.cmd 之后才会生效。
)
if not exist "backend\src\main\resources\static\index.html" (
  echo 【失败】backend\src\main\resources\static 里没有 index.html，没有页面可以同步。
  echo         怎么办：先让第 4 步的打包成功，再重新运行本脚本。
  if not defined BLOCKER set "BLOCKER=没有可以同步的前端页面"
  goto :step6
)
robocopy "backend\src\main\resources\static" "backend\target\classes\static" /MIR /NFL /NDL /NJH /NJS /NC /NS >nul
if errorlevel 8 (
  echo 【失败】同步到 backend\target\classes\static 没有成功。
  echo         怎么办：确认 backend\target 目录可写，然后重新运行本脚本。
  if not defined BLOCKER set "BLOCKER=页面同步到后端失败"
  goto :step6
)
if not exist "backend\target\classes\static\index.html" (
  echo 【失败】同步以后 backend\target\classes\static 里还是没有 index.html。
  echo         怎么办：确认 backend\target\classes 存在，然后重新运行本脚本。
  if not defined BLOCKER set "BLOCKER=页面同步的结果不对"
  goto :step6
)
fc /b "backend\src\main\resources\static\index.html" "backend\target\classes\static\index.html" >nul 2>&1
if errorlevel 1 (
  echo 【失败】两个 index.html 不一样，后端启动后可能还是旧页面。
  echo         怎么办：重新运行本脚本；如果还是不一样，把这个情况告诉老师。
  if not defined BLOCKER set "BLOCKER=同步后两个 index.html 不一致"
  goto :step6
)
echo   两个 index.html 完全一致，后端启动后提供的就是这份页面。
echo 【通过】第 5 步

REM ---------------------------------------------------------------- 第 6 步
:step6
echo.
echo ---------- 第 6 步 / 共 8 步：后端要不要重新编译 ----------
if "%DO_BACKEND%"=="0" (
  echo   这次不重新编译后端，这是默认行为。
  echo   原因：start.cmd 自己从不主动重新编译，答辩前重新编译有可能把一份本来能用的
  echo         构建弄坏，所以默认运行不会动 backend\target\classes 里的 class 文件。
  echo   你确实需要重新编译时，运行：prepare-defense.cmd /rebuild
  echo 【通过】第 6 步
  goto :step7
)
echo   你指定了 /rebuild，现在重新编译后端，这一步可能要等几分钟。
pushd backend
call mvnw.cmd -B -o compile > "%WORK%\mvn.log" 2>&1
set "MVN_RC=%ERRORLEVEL%"
popd
if not "%MVN_RC%"=="0" (
  echo 【失败】后端重新编译没有成功。
  echo         这是什么意思：backend\target\classes 可能被改坏了一部分。
  echo         怎么办：打开 %WORK%\mvn.log 看最后的报错，修好以后先双击 start.cmd 确认能起来。
  if not defined BLOCKER set "BLOCKER=后端重新编译失败"
  goto :step7
)
echo   重新编译成功。
echo 【通过】第 6 步

REM ---------------------------------------------------------------- 第 7 步
:step7
echo.
echo ---------- 第 7 步 / 共 8 步：检查演示数据播种脚本 ----------
set "SEEDER=D:\AAA_Software\Code\Code\temporary\defense-seed\defense-seed.ps1"
if exist "%SEEDER%" (
  echo   找到了播种脚本：%SEEDER%
  echo   提醒：它会写数据，而且需要你指定演示开始的时间，本脚本不会替你运行它。
  echo         演示数据会过期，请在答辩前一刻再运行它。
) else (
  echo   没有找到播种脚本：%SEEDER%
  echo   如果演示数据会过期，答辩前要确认它已经准备好；本脚本不会替你运行它。
)
echo 【通过】第 7 步

REM ---------------------------------------------------------------- 第 8 步
:step8
echo.
echo ---------- 第 8 步 / 共 8 步：结论 ----------
echo.
if defined BLOCKER goto :notready
echo 可以答辩：直接双击 start.cmd
goto :finish
:notready
echo 先别答辩：%BLOCKER%
:finish
echo.
echo   答辩当天：双击 start.cmd，然后打开 http://localhost:8089 ，按一次 Ctrl+F5
echo.
echo 按任意键关闭这个窗口...
pause >nul
if defined BLOCKER goto :exit1
endlocal
exit /b 0

:exit1
endlocal
exit /b 1

:stopped
echo   后面的步骤先不做了：把上面这一项修好，再重新运行本脚本。
goto :step8

:badarg
echo.
echo 参数不认识：%~1
echo 本脚本只支持一个可选参数：
echo   /rebuild   额外重新编译后端，默认不编译
echo 现在什么都不做，直接退出。
echo.
echo 按任意键关闭这个窗口...
pause >nul
endlocal
exit /b 2
