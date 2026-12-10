# Stop the backend (8089) and the workspace MySQL instance (3307).
# The system MySQL80 service on 3306 is left alone.
# ASCII-only output on purpose: Windows cmd uses the system ANSI code page.

$ErrorActionPreference = 'SilentlyContinue'

# Only processes we start are ever killed: the backend is java.exe, the workspace
# MySQL is mysqld.exe. Anything else on these ports belongs to someone else.
$expected = @{ 8089 = 'java.exe'; 3307 = 'mysqld.exe' }

function Stop-Mysqld($proc, [int]$port) {
    # taskkill without /F cannot stop mysqld (it has no window), so ask the server
    # to shut down; a forced kill is only the fallback, and it costs crash recovery
    # on the next start. mysqladmin signs in with the same account the backend uses
    # (DB_USERNAME, default root); the password goes through MYSQL_PWD, never -p, so
    # it stays off the command line and an empty password is still sent correctly.
    if ($env:DB_PASSWORD) { $env:MYSQL_PWD = $env:DB_PASSWORD }
    $user = if ($env:DB_USERNAME) { $env:DB_USERNAME } else { 'root' }
    $admin = Join-Path (Split-Path $proc.ExecutablePath) 'mysqladmin.exe'
    $listening = Get-NetTCPConnection -State Listen -LocalPort $port
    if ($listening -and (Test-Path $admin)) {
        Write-Host "asking mysqld PID $($proc.ProcessId) on port $port to shut down ..."
        & $admin -h 127.0.0.1 -P $port -u $user --connect-timeout=5 shutdown 2>&1 | Out-Null
    } elseif (-not (Test-Path $admin)) {
        Write-Host "[WARN] mysqladmin.exe not found next to mysqld"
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
        if ("$name.exe" -ne $expected[$port]) {
            Write-Host "[WARN] port $port is held by PID $procId ($name), not $($expected[$port]); left alone"
            continue
        }
        if ($expected[$port] -eq 'mysqld.exe') {
            $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$procId"
            if ($proc) { Stop-Mysqld $proc $port }
        } else {
            Write-Host "stopping port $port, PID $procId ($name) ..."
            Stop-Process -Id $procId -Force
        }
    }
}

foreach ($port in 8089, 3307) { Stop-PortListener $port }

# Fallback: processes may be alive without holding the port yet.
Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
    Where-Object { $_.CommandLine -like '*FerryApplication*' } |
    ForEach-Object {
        Write-Host "stopping backend process PID $($_.ProcessId) ..."
        Stop-Process -Id $_.ProcessId -Force
    }

# Same fallback for the workspace mysqld, matched on its data dir so that the
# system MySQL80 service (other data dir, port 3306) is never touched. This also
# catches the parent mysqld, which does not own the listening socket.
$dataDir = if ($env:MYSQL_DATA_DIR) { $env:MYSQL_DATA_DIR } else { Join-Path $PSScriptRoot 'temporary\mysql-local\data' }
Get-CimInstance Win32_Process -Filter "Name='mysqld.exe'" |
    Where-Object { $_.CommandLine -and $_.CommandLine -like "*$dataDir*" } |
    ForEach-Object {
        $port = if ($_.CommandLine -match '--port=(\d+)') { [int]$Matches[1] } else { 3307 }
        Write-Host "stopping workspace mysqld PID $($_.ProcessId) ..."
        Stop-Mysqld $_ $port
    }

Start-Sleep -Seconds 2

$failed = $false
foreach ($port in 8089, 3307) {
    $still = Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue
    if ($still) {
        Write-Host "[WARN] port $port is still listening"
        $failed = $true
    } else {
        Write-Host "port $port stopped"
    }
}

if ($failed) { exit 1 }
exit 0
