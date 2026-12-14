@echo off
REM Run backend directly with java: target/classes plus target/cp.txt, no spring-boot:run fork.
REM Prereq: mvnw.cmd compile and dependency:build-classpath already run.
REM FERRY_REMEMBER_ME_KEY must be set when run.cmd is used on its own. start.cmd only
REM supplies one when FERRY_DEMO_MODE=1; otherwise the backend refuses to start without it.
REM The classpath is ~11KB: FOR /F drops over-long lines, so PowerShell writes a java argfile.
REM Two argfile details on Windows:
REM   * java reads @argfile using the platform ANSI default code page ([Text.Encoding]::Default
REM     in Windows PowerShell 5.1), while Maven on JDK 21+ may write target/cp.txt as UTF-8.
REM     Decode target/cp.txt as strict UTF-8 (stripping optional BOM) with fallback to Default,
REM     then emit target/run.args in Default encoding so non-ASCII paths stay intact.
REM   * every entry quoted AND with \ turned into /. Inside quotes java treats \ as an escape,
REM     so "C:\dir with space" is mangled while "C:/dir with space" works.
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -Command "$raw = [IO.File]::ReadAllBytes((Resolve-Path -LiteralPath 'target/cp.txt').Path); try { $cp = (New-Object System.Text.UTF8Encoding($false, $true)).GetString($raw).TrimStart([char]0xFEFF).Trim() } catch [System.Text.DecoderFallbackException] { $cp = [Text.Encoding]::Default.GetString($raw).Trim() }; $dq = [char]34; $entries = @('target/classes') + ($cp -split ';' | Where-Object { $_ }); $q = ($entries | ForEach-Object { $dq + ($_ -replace '\\','/') + $dq }) -join ';'; $text = '-cp ' + $q + [Environment]::NewLine + 'com.gdou.ferry.FerryApplication' + [Environment]::NewLine; [IO.File]::WriteAllText((Join-Path $PWD 'target/run.args'), $text, [Text.Encoding]::Default)"
if errorlevel 1 exit /b 1
java @target/run.args %*
endlocal
