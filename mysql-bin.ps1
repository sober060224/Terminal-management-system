# 找出本机 MySQL 的可执行文件，输出一行路径；找不到就什么都不输出。
# 查找顺序：FERRY_MYSQL_HOME -> PATH 上的 mysqld -> 注册成 Windows 服务的安装 -> 常见 Program Files 安装目录。
# client / admin 就是同目录下的 mysql.exe / mysqladmin.exe（不存在就不输出）。
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File mysql-bin.ps1 server|client|admin
# Keep this file UTF-8 WITH BOM: PowerShell 5.1 reads a BOM-less .ps1 as ANSI (GBK here), the
# Chinese comments below turn into mojibake and can swallow the next line, which silently broke
# the client/admin branch until the BOM was added.
param(
    [ValidateSet('server', 'client', 'admin')]
    [string] $Which = 'server'
)

$server = $null
if (-not [string]::IsNullOrWhiteSpace($env:FERRY_MYSQL_HOME)) {
    $fromHome = Join-Path $env:FERRY_MYSQL_HOME.Trim() 'bin\mysqld.exe'
    if (Test-Path -LiteralPath $fromHome -PathType Leaf) {
        $server = $fromHome
    }
}
if ($null -eq $server) {
    $cmd = Get-Command mysqld.exe -ErrorAction SilentlyContinue
    if ($null -ne $cmd) {
        $server = $cmd.Source
    }
}
if ($null -eq $server) {
    $svc = Get-CimInstance Win32_Service -ErrorAction SilentlyContinue |
        Where-Object { $_.PathName -match 'mysqld' } |
        Select-Object -First 1
    if ($null -ne $svc -and $null -ne $svc.PathName) {
        $m = [regex]::Match($svc.PathName, '^"?([^"]*mysqld\.exe)')
        if ($m.Success -and (Test-Path -LiteralPath $m.Groups[1].Value -PathType Leaf)) {
            $server = $m.Groups[1].Value
        }
    }
}
if ($null -eq $server) {
    $roots = @($env:ProgramFiles, ${env:ProgramFiles(x86)}) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    foreach ($root in $roots) {
        $pattern = Join-Path $root 'MySQL\MySQL Server*\bin\mysqld.exe'
        $found = Get-Item -Path $pattern -ErrorAction SilentlyContinue |
            Sort-Object FullName -Descending |
            Select-Object -First 1
        if ($null -ne $found) {
            $server = $found.FullName
            break
        }
    }
}

if ($null -eq $server) { return }
if ($Which -eq 'server') {
    Write-Output $server
    return
}

# client / admin 必须真的存在：找不到就什么都不输出，让调用方自己报错，
# 而不是把 mysqld.exe 的路径拿去当 mysql 客户端用。
$name = if ($Which -eq 'client') { 'mysql.exe' } else { 'mysqladmin.exe' }
$tool = Join-Path (Split-Path $server) $name
if (Test-Path -LiteralPath $tool -PathType Leaf) { Write-Output $tool }
