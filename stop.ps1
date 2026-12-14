# Stop the backend (8089) and the workspace MySQL instance (3307).
# The system MySQL80 service on 3306 is left alone.
# ASCII-only output on purpose: Windows cmd uses the system ANSI code page.

$ErrorActionPreference = 'SilentlyContinue'

# Only processes we start are ever killed: the backend is java.exe, the workspace
# MySQL is mysqld.exe. Anything else on these ports belongs to someone else.
$expected = @{ 8089 = 'java.exe'; 3307 = 'mysqld.exe' }

# Ownership check: a java.exe / mysqld.exe on our ports is only ours when its
# command line points at this repo. Otherwise another instance on the same port
# would be killed by mistake.
# The repo this script belongs to: this file sits in the repo root, so $PSScriptRoot
# is already it (Split-Path -Parent would step up out of the repo). $PSScriptRoot can be
# reached through a junction, so resolve it to a real path before comparing.
$repoRoot = [IO.Path]::GetFullPath($PSScriptRoot)
$dataDir = if ($env:MYSQL_DATA_DIR) { $env:MYSQL_DATA_DIR } else { Join-Path $repoRoot 'temporary\mysql-local\data' }
$dataDir = [IO.Path]::GetFullPath($dataDir)
# This repo's own java argfile: run.cmd writes it to backend\target\run.args.
$argFile = [IO.Path]::GetFullPath((Join-Path $repoRoot 'backend\target\run.args'))
# FERRY_STOP_FORCE=1 is an explicit opt-in: stop whatever java.exe holds 8089 without
# the ownership check (for a backend the checks below cannot prove is ours).
$force = $env:FERRY_STOP_FORCE -eq '1'
if ($force) { Write-Host '[INFO] FERRY_STOP_FORCE=1: stopping the port 8089 listener without the ownership check' }
# Ancestors that may have launched our backend, with their path relative to $repoRoot:
# start.cmd (what start.cmd itself uses) and backend\run.cmd (started by hand / from an IDE).
# Both are checked against this repo's path, so another clone's copy does not count.
$launchers = @('start.cmd', 'backend\run.cmd')

function Test-StartedHere([int]$processId) {
    # start.cmd / run.cmd launch the backend as their own child, so walking up the parent
    # chain until we meet one of this repo's launchers proves the process is ours. An
    # unrelated java.exe that merely happens to use a run.args argfile has a different
    # ancestry and is rejected. The launcher must also be *this* repo's copy: another
    # clone's start.cmd has the same file name, so the command line has to contain $repoRoot.
    $cur = $processId
    for ($i = 0; $i -lt 8; $i++) {
        $p = Get-CimInstance Win32_Process -Filter "ProcessId=$cur"
        if (-not $p) { return $false }
        if ($p.Name -eq 'cmd.exe' -and $p.CommandLine) {
            foreach ($launcher in $launchers) {
                if ($p.CommandLine.IndexOf($launcher, [StringComparison]::OrdinalIgnoreCase) -lt 0) { continue }
                if (-not (Test-Path -LiteralPath (Join-Path $repoRoot $launcher))) { continue }
                if ($p.CommandLine.IndexOf($repoRoot, [StringComparison]::OrdinalIgnoreCase) -lt 0) { continue }
                return $true
            }
        }
        $next = $p.ParentProcessId
        if (-not $next -or $next -eq $cur) { return $false }
        $cur = $next
    }
    return $false
}

function Test-Owned($proc, [int]$port) {
    $cmd = $proc.CommandLine
    if (-not $cmd) { return $false }
    if ($expected[$port] -eq 'java.exe') {
        if ($cmd -notmatch 'run\.args' -and $cmd -notmatch 'FerryApplication') { return $false }
        # The parent chain alone cannot prove ownership: a backend started from
        # PowerShell, a terminal or an IDE has no start.cmd / run.cmd above it. The
        # argfile the JVM was launched with does name the repo, so compare it with
        # this repo's own copy. run.cmd launches "java @target/run.args" with
        # cwd = backend and Win32_Process exposes no working directory, so a relative
        # token is resolved against backend\, an absolute one is compared as is.
        foreach ($m in [regex]::Matches($cmd, '@"?([^"\s]*run\.args)"?')) {
            $used = $m.Groups[1].Value
            # Only a rooted token can prove which clone launched this JVM: a relative
            # "target/run.args" is written by any clone's run.cmd, so resolving it
            # against this repo would match every clone. Those fall through to the
            # parent-chain test instead.
            if (-not [IO.Path]::IsPathRooted($used)) { continue }
            if ([String]::Equals([IO.Path]::GetFullPath($used), $argFile, [StringComparison]::OrdinalIgnoreCase)) { return $true }
        }
        return Test-StartedHere $proc.ProcessId
    }
    return $cmd.IndexOf($dataDir, [StringComparison]::OrdinalIgnoreCase) -ge 0
}

function Stop-Mysqld($proc, [int]$port) {
    # taskkill without /F cannot stop mysqld (it has no window), so ask the server
    # to shut down; a forced kill is only the fallback, and it costs crash recovery
    # on the next start. mysqladmin signs in with the same account the backend uses
    # (DB_USERNAME, default root); the password goes through MYSQL_PWD, never -p, so
    # it stays off the command line and an empty password is still sent correctly.
    $user = if ($env:DB_USERNAME) { $env:DB_USERNAME } else { 'root' }
    $exe = $proc.ExecutablePath
    if (-not $exe) {
        Write-Host "[WARN] cannot read the executable path of PID $($proc.ProcessId); not touching it"
        return
    }
    $admin = Join-Path (Split-Path $exe) 'mysqladmin.exe'
    if (-not (Test-Path $admin)) {
        Write-Host "[WARN] mysqladmin.exe not found next to $exe; not touching PID $($proc.ProcessId)"
        return
    }
    $listening = Get-NetTCPConnection -State Listen -LocalPort $port
    if (-not $listening) { return }

    # MYSQL_PWD must be set to exactly DB_PASSWORD, including when DB_PASSWORD is
    # empty: a stale MYSQL_PWD left over from an earlier session would otherwise
    # still be sent to mysqladmin. The caller's own value is restored afterwards so
    # an interactive PowerShell session is not left modified.
    $hadPwd = Test-Path Env:MYSQL_PWD
    $prevPwd = $env:MYSQL_PWD
    try {
        $env:MYSQL_PWD = if ($null -eq $env:DB_PASSWORD) { '' } else { $env:DB_PASSWORD }
        Write-Host "asking mysqld PID $($proc.ProcessId) on port $port to shut down ..."
        & $admin -h 127.0.0.1 -P $port -u $user --connect-timeout=5 shutdown 2>&1 | Out-Null
    } finally {
        if ($hadPwd) { $env:MYSQL_PWD = $prevPwd } else { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
    }

    for ($i = 0; $i -lt 10; $i++) {
        if (-not (Get-Process -Id $proc.ProcessId -ErrorAction SilentlyContinue)) { return }
        Start-Sleep -Seconds 1
    }
    Write-Host "[WARN] PID $($proc.ProcessId) did not shut down within 10s, forcing"
    Stop-Process -Id $proc.ProcessId -Force
}

function Stop-PortListener([int]$port) {
    $conns = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
    foreach ($procId in ($conns | Select-Object -ExpandProperty OwningProcess -Unique)) {
        if (-not $procId -or $procId -eq 0 -or $procId -eq $PID) { continue }
        $name = (Get-Process -Id $procId -ErrorAction SilentlyContinue).ProcessName
        if (-not $name) { continue }  # the process exited between the two lookups
        if ("$name.exe" -ne $expected[$port]) {
            Write-Host "[WARN] port $port is held by PID $procId ($name), not $($expected[$port]); left alone"
            continue
        }
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$procId"
        if (-not $proc) { continue }
        if ($port -eq 8089 -and $force) {
            Write-Host "[INFO] FERRY_STOP_FORCE=1: stopping PID $procId ($name) on port 8089 without the ownership check"
        } elseif (-not (Test-Owned $proc $port)) {
            Write-Host "[WARN] port $port is held by PID $procId ($name), but its command line does not point at this repo; left alone"
            continue
        }
        if ($expected[$port] -eq 'mysqld.exe') {
            Stop-Mysqld $proc $port
        } else {
            Write-Host "stopping port $port, PID $procId ($name) ..."
            Stop-Process -Id $procId -Force
        }
    }
}

# All or nothing: the backend goes first, and MySQL is only touched once port 8089 is
# confirmed free. Stopping MySQL while the backend stays alive would leave the system
# half stopped - backend up, database gone, every page broken.
Stop-PortListener 8089

# Fallback: processes may be alive without holding the port yet.
Get-CimInstance Win32_Process -Filter "Name='java.exe'" | ForEach-Object {
    if ($_.CommandLine -and (Test-Owned $_ 8089)) {
        Write-Host "stopping backend process PID $($_.ProcessId) ..."
        Stop-Process -Id $_.ProcessId -Force
    } else {
        # Never exit looking successful while a java.exe is still running: name every
        # process this script left alone, together with the command to stop it by hand.
        Write-Host "[WARN] java.exe PID $($_.ProcessId) left alone (not started from this repo); run: taskkill /PID $($_.ProcessId) /F"
    }
}

Start-Sleep -Seconds 2

if (Get-NetTCPConnection -State Listen -LocalPort 8089 -ErrorAction SilentlyContinue) {
    Write-Host '[WARN] port 8089 is still listening'
    Write-Host '[WARN] backend not stopped; MySQL on port 3307 left running (no half stop)'
    Write-Host '[WARN] rerun with FERRY_STOP_FORCE=1, or: taskkill /PID <pid> /F, then run stop again'
    exit 1
}
Write-Host 'port 8089 stopped'

Stop-PortListener 3307

# Same fallback for the workspace mysqld, matched on its data dir so that the
# system MySQL80 service (other data dir, port 3306) is never touched. This also
# catches the parent mysqld, which does not own the listening socket.
Get-CimInstance Win32_Process -Filter "Name='mysqld.exe'" |
    Where-Object { $_.CommandLine -and (Test-Owned $_ 3307) } |
    ForEach-Object {
        $port = if ($_.CommandLine -match '--port=(\d+)') { [int]$Matches[1] } else { 3307 }
        Write-Host "stopping workspace mysqld PID $($_.ProcessId) ..."
        Stop-Mysqld $_ $port
    }

Start-Sleep -Seconds 2

if (Get-NetTCPConnection -State Listen -LocalPort 3307 -ErrorAction SilentlyContinue) {
    Write-Host '[WARN] port 3307 is still listening'
    exit 1
}
Write-Host 'port 3307 stopped'
exit 0
