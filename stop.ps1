# Stop the backend (8089) and the workspace MySQL instance (3307).
# The system MySQL80 service on 3306 is left alone.
# ASCII-only output on purpose: Windows cmd uses the system ANSI code page.

$ErrorActionPreference = 'SilentlyContinue'

# Only processes we start are ever killed: the backend is java.exe, the workspace
# MySQL is mysqld.exe. Anything else on these ports belongs to someone else.
$expected = @{ 8089 = 'java.exe'; 3307 = 'mysqld.exe' }

function Stop-Graceful([int]$procId) {
    # taskkill without /F sends WM_CLOSE, which mysqld turns into a clean shutdown
    # (no crash recovery on the next start). Force only if it is still alive.
    & taskkill.exe /PID $procId 2>&1 | Out-Null
    for ($i = 0; $i -lt 10; $i++) {
        if (-not (Get-Process -Id $procId -ErrorAction SilentlyContinue)) { return }
        Start-Sleep -Seconds 1
    }
    Write-Host "[WARN] PID $procId ignored the shutdown request, forcing"
    Stop-Process -Id $procId -Force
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
        Write-Host "stopping port $port, PID $procId ($name) ..."
        if ($expected[$port] -eq 'mysqld.exe') { Stop-Graceful $procId }
        else { Stop-Process -Id $procId -Force }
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
# system MySQL80 service (other data dir, port 3306) is never touched.
$dataDir = if ($env:MYSQL_DATA_DIR) { $env:MYSQL_DATA_DIR } else { Join-Path $PSScriptRoot 'temporary\mysql-local\data' }
Get-CimInstance Win32_Process -Filter "Name='mysqld.exe'" |
    Where-Object { $_.CommandLine -and $_.CommandLine -like "*$dataDir*" } |
    ForEach-Object {
        Write-Host "stopping workspace mysqld PID $($_.ProcessId) ..."
        Stop-Graceful $_.ProcessId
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
