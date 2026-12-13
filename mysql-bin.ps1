# 找出本机 MySQL 的可执行文件，输出一行路径；找不到就什么都不输出。
# 查找顺序：PATH 上的 mysqld → 注册成 Windows 服务的安装（从 ImagePath 里抠出 mysqld.exe）。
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
$cmd = Get-Command mysqld.exe -ErrorAction SilentlyContinue
if ($null -ne $cmd) {
    $server = $cmd.Source
} else {
    $svc = Get-CimInstance Win32_Service -ErrorAction SilentlyContinue |
        Where-Object { $_.PathName -match 'mysqld' } |
        Select-Object -First 1
    if ($null -ne $svc -and $null -ne $svc.PathName) {
        $m = [regex]::Match($svc.PathName, '^"?([^"]*mysqld\.exe)')
        if ($m.Success) { $server = $m.Groups[1].Value }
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
if (Test-Path $tool) { Write-Output $tool }
