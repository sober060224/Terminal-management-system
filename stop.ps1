# Stop the backend (8089) and the repo-local MySQL instance (3307).
# The system MySQL80 service on 3306 is left alone.
# Only what start.cmd started is touched: the backend is matched by its main class and MySQL
# by the pid file mysqld writes into the repo-local data dir. Killing "whatever listens on
# 3307" would also take down an unrelated service that happens to use that port.
# ASCII-only output on purpose: Windows cmd uses the system ANSI code page.

$ErrorActionPreference = 'SilentlyContinue'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
    Where-Object { $_.CommandLine -like '*FerryApplication*' -or $_.CommandLine -like '*run.args*' } |
    ForEach-Object {
        Write-Host "stopping backend process PID $($_.ProcessId) ..."
        # No graceful-shutdown endpoint exists on the backend, so terminating it is all there is.
        Stop-Process -Id $_.ProcessId -Force
    }

$dataDir = if ($env:MYSQL_DATA_DIR) { $env:MYSQL_DATA_DIR } else { Join-Path $root 'temporary\mysql-local\data' }
$pidFile = Get-ChildItem -Path $dataDir -Filter '*.pid' | Select-Object -First 1
if ($null -eq $pidFile) {
    Write-Host "[WARN] no pid file under ${dataDir}: MySQL was not started by start.cmd, leaving it alone"
} else {
    $mysqlPid = (Get-Content -LiteralPath $pidFile.FullName -Raw).Trim()
    # Match the pid against the command line start.cmd used (--datadir=...), so a reused pid that now
    # belongs to the system MySQL80 service is never killed.
    $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$mysqlPid"
    if ($null -eq $proc -or $proc.Name -ne 'mysqld.exe' -or $proc.CommandLine -notlike "*$dataDir*") {
        Write-Host "[WARN] pid $mysqlPid in $($pidFile.Name) is not the repo-local mysqld: leaving MySQL alone"
    } else {
        # Clean shutdown first: mysqladmin lets mysqld flush and exit, a force kill can lose pages.
        if (-not $env:DB_USERNAME) { $env:DB_USERNAME = 'root' }
        $env:MYSQL_PWD = $env:DB_PASSWORD
        $portMatch = [regex]::Match($proc.CommandLine, '--port=(\d+)')
        $port = if ($portMatch.Success) { $portMatch.Groups[1].Value } else { '3307' }
        $admin = & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $root 'mysql-bin.ps1') admin
        $clean = $false
        if ($admin) {
            # Quoted: PowerShell does not expand $port after "-P", it would pass "-P$port" literally.
            & $admin --protocol=TCP -h127.0.0.1 "-P$port" "-u$($env:DB_USERNAME)" shutdown | Out-Null
            if ($LASTEXITCODE -eq 0) {
                $clean = $true
                Write-Host "mysqld (PID $mysqlPid) shut down cleanly on port $port"
            }
        }
        if (-not $clean) {
            Write-Host "mysqladmin shutdown unavailable or failed: force stopping mysqld PID $mysqlPid ..."
            Stop-Process -Id $mysqlPid -Force
        }
    }
}

Start-Sleep -Seconds 2

foreach ($port in 8089, 3307) {
    $still = Get-NetTCPConnection -State Listen -LocalPort $port
    if ($still) { Write-Host "[WARN] port $port is still listening" }
    else { Write-Host "port $port stopped" }
}
