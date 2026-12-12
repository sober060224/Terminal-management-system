@echo off
REM Run backend directly with java: target/classes plus target/cp.txt, no spring-boot:run fork.
REM Prereq: mvnw.cmd compile and dependency:build-classpath already run.
REM FERRY_REMEMBER_ME_KEY must be set when run.cmd is used on its own: start.cmd supplies a
REM development default, this script does not, and the backend refuses to start without it.
REM The classpath is ~11KB: FOR /F drops over-long lines, so PowerShell writes a java argfile.
REM Two argfile details, both verified on JDK 24 / Windows:
REM   * encoding = [Text.Encoding]::Default on both sides. java reads @argfile with the platform
REM     default charset and Maven writes target/cp.txt with it too, so a UTF-8 argfile would
REM     break any non-ASCII path (e.g. a Chinese user name).
REM   * every entry quoted AND with \ turned into /. Inside quotes java treats \ as an escape,
REM     so "C:\dir with space" is mangled while "C:/dir with space" works.
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -Command "$dq = [char]34; $cp = (Get-Content -LiteralPath 'target/cp.txt' -Raw -Encoding Default).Trim(); $entries = @('target/classes') + ($cp -split ';' | Where-Object { $_ }); $q = ($entries | ForEach-Object { $dq + ($_ -replace '\\','/') + $dq }) -join ';'; $text = '-cp ' + $q + [Environment]::NewLine + 'com.gdou.ferry.FerryApplication' + [Environment]::NewLine; [IO.File]::WriteAllText('target/run.args', $text, [Text.Encoding]::Default)"
java @target/run.args %*
endlocal
