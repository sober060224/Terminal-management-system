#requires -Version 5.1
<#
  defense-seed.ps1 —— 答辩前预置演示票（只往 orders / ticket 插入，只把 seat 置为已售）

  用法：
      powershell -NoProfile -ExecutionPolicy Bypass -File defense-seed.ps1 -Start "2026-12-17 09:30"

  规则来源（只读引用，未改动）：
      FareRules.java      发船后拒退；剩余 > 120 分钟全额退；<= 120 分钟扣 20%
      OrderService.java   改签要求原班次与目标班次都在 now+60 之后；只有已支付票可退 / 可改
      OrderService.java   一人一票：同一身份证在同一班次不能有两张有效票

  硬约束：
      只连 127.0.0.1:3307 / ferry_system；口令取 DB_PASSWORD 环境变量且从不打印
      脚本里只有 SELECT / INSERT / UPDATE / START TRANSACTION / COMMIT / SET
      不调用任何 seed、import、reset 脚本；不碰任何已经有订单的班次
      （因此不会碰订单 1、订单 2，也不会碰班次 45 上那张已预置的票）

  退出码：0 成功（含「已存在，无需创建」）；2 环境 / 连接被拒；3 计划无法满足；4 备份失败；5 写入失败
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string] $Start
)

$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

# ---------------------------------------------------------------- 固定目标
$DbHost = '127.0.0.1'
$DbPort = 3307
$DbName = 'ferry_system'
# DB_USERNAME is optional: the local instance created by start.cmd uses root.
$DbUser = if ([string]::IsNullOrEmpty($env:DB_USERNAME)) { 'root' } else { $env:DB_USERNAME }
$WorkDir = Join-Path (Split-Path -Parent $PSScriptRoot) 'temporary\defense-seed'

# ---------------------------------------------------------------- 规则常量
$FullRefundMinutes = 120      # FareRules.FULL_REFUND_MINUTES
$RebookMinutes = 60           # OrderService.REBOOK_MINUTES_BEFORE_DEPARTURE
$LateDeductRatio = [decimal]0.20  # FareRules.LATE_DEDUCT_RATIO
$MarginMinutes = 150          # 全额退票票至少留 150 分钟余量
$IdealDeductMin = 60          # 扣费票理想区间下限
$IdealDeductMax = 110         # 扣费票理想区间上限
$IdealRebookMin = 30          # 改签票理想区间下限
$IdealRebookMax = 45          # 改签票理想区间上限

# ---------------------------------------------------------------- 演示乘客（固定身份证前 17 位）
# 这四个号只由本脚本使用，重复运行时靠它识别「这份演示数据已经存在」。
$Identities = [ordered]@{
    a = [pscustomobject]@{ Key = 'a'; Demo = '全额退票';   Name = '演示丁'; Base17 = '44010019900101591'; Phone = '13800000014' }
    b = [pscustomobject]@{ Key = 'b'; Demo = '扣 20% 手续费'; Name = '演示甲'; Base17 = '44010019900101588'; Phone = '13800000011' }
    c = [pscustomobject]@{ Key = 'c'; Demo = '改签被拒';   Name = '演示乙'; Base17 = '44010019900101589'; Phone = '13800000012' }
    d = [pscustomobject]@{ Key = 'd'; Demo = '售票员业绩'; Name = '演示丙'; Base17 = '44010019900101590'; Phone = '13800000013' }
}

# ---------------------------------------------------------------- 工具
function Get-IdCardCheckDigit {
    param([string] $Base17)
    $weights = @(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    $codes = @('1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2')
    $sum = 0
    for ($i = 0; $i -lt 17; $i++) { $sum += [int]::Parse($Base17[$i].ToString()) * $weights[$i] }
    return $codes[$sum % 11]
}

function Test-IdCard {
    param([string] $IdCard)
    if ($IdCard.Length -ne 18) { return $false }
    return ((Get-IdCardCheckDigit $IdCard.Substring(0, 17)) -eq $IdCard.Substring(17, 1))
}

function Get-MySqlBin {
    param([string] $Name)
    $candidates = @()
    if ($env:FERRY_MYSQL_HOME) { $candidates += (Join-Path $env:FERRY_MYSQL_HOME "bin\$Name.exe") }
    $candidates += "D:\AAA_Software\MySQL\MySQL Server 8.0\bin\$Name.exe"
    $cmd = Get-Command "$Name.exe" -ErrorAction SilentlyContinue
    if ($cmd) { $candidates += $cmd.Source }
    foreach ($p in $candidates) {
        if ($p -and (Test-Path -LiteralPath $p)) { return $p }
    }
    throw "找不到 $Name.exe，请设置 FERRY_MYSQL_HOME"
}

function Invoke-MySql {
    param([string] $Sql)
    $mysql = Get-MySqlBin 'mysql'
    $tmp = [System.IO.Path]::GetTempFileName()
    $out = [System.IO.Path]::GetTempFileName()
    $err = [System.IO.Path]::GetTempFileName()
    $enc = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($tmp, $Sql, $enc)
    $hadPwd = Test-Path Env:MYSQL_PWD
    $prevPwd = $env:MYSQL_PWD
    $env:MYSQL_PWD = $DbPassword
    try {
        $p = Start-Process -FilePath $mysql -PassThru -NoNewWindow -Wait `
            -ArgumentList @('--protocol=TCP', '-h', $DbHost, '-P', "$DbPort", '-u', $DbUser,
                '-D', $DbName, '--default-character-set=utf8mb4', '-N', '-B') `
            -RedirectStandardInput $tmp `
            -RedirectStandardOutput $out -RedirectStandardError $err
        $stdout = [System.IO.File]::ReadAllText($out, [System.Text.Encoding]::UTF8)
        $stderr = [System.IO.File]::ReadAllText($err, [System.Text.Encoding]::UTF8)
        if ($p.ExitCode -ne 0) {
            throw ("mysql 退出码 {0}：{1}" -f $p.ExitCode, $stderr.Trim())
        }
        $rows = @($stdout -split "`r?`n" | Where-Object { $_.Length -gt 0 })
        return ,$rows
    }
    finally {
        # The password must not outlive this call: a later mysql invocation would
        # silently inherit it. Restore the caller's own value, if there was one.
        if ($hadPwd) { $env:MYSQL_PWD = $prevPwd } else { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
        Remove-Item -LiteralPath $tmp, $out, $err -ErrorAction SilentlyContinue
    }
}

function Invoke-MySqlDump {
    param([string] $Target)
    $dump = Get-MySqlBin 'mysqldump'
    $err = [System.IO.Path]::GetTempFileName()
    $hadPwd = Test-Path Env:MYSQL_PWD
    $prevPwd = $env:MYSQL_PWD
    $env:MYSQL_PWD = $DbPassword
    try {
        $p = Start-Process -FilePath $dump -PassThru -NoNewWindow -Wait `
            -ArgumentList @('--protocol=TCP', '-h', $DbHost, '-P', "$DbPort", '-u', $DbUser,
                '--single-transaction', '--routines', '--triggers', '--events',
                '--default-character-set=utf8mb4', "--result-file=$Target", $DbName) `
            -RedirectStandardError $err
        $stderr = [System.IO.File]::ReadAllText($err, [System.Text.Encoding]::UTF8)
        if ($p.ExitCode -ne 0) { throw ("mysqldump 退出码 {0}：{1}" -f $p.ExitCode, $stderr.Trim()) }
    }
    finally {
        # The password must not outlive this call: restore the caller's own value.
        if ($hadPwd) { $env:MYSQL_PWD = $prevPwd } else { Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue }
        Remove-Item -LiteralPath $err -ErrorAction SilentlyContinue
    }
}

function Parse-DbDateTime {
    param([string] $Text)
    return [datetime]::ParseExact($Text.Trim(), 'yyyy-MM-dd HH:mm:ss',
        [System.Globalization.CultureInfo]::InvariantCulture)
}

function Fmt {
    param([datetime] $T)
    return $T.ToString('yyyy-MM-dd HH:mm:ss')
}

function Money {
    param([decimal] $Value)
    return ([Math]::Round($Value, 2, [MidpointRounding]::AwayFromZero)).ToString('0.00')
}

function Say {
    param([string] $Text = '')
    Write-Host $Text
}

$createdInfo = @{}

function Buyer-Text {
    param([int64] $Id)
    $u = $passengers | Where-Object { $_.Id -eq $Id }
    if ($u) { return "下单账号 $($u.Username)(id $Id)" }
    return "下单人 id $Id"
}

function Show-Summary {
    Say ""
    Say "==== 演示对照表（现场按这个讲）===="
    foreach ($key in @('a', 'b', 'c', 'd')) {
        $p = $plan[$key]
        $identity = $Identities[$key]
        if ($p.Existing) {
            $t = $p.Ticket
            $depart = $t.Depart; $price = $t.Price; $seatNo = $t.SeatNo; $seatId = $t.SeatId
            $schedId = $t.ScheduleId; $ticketId = $t.TicketId; $orderId = $t.OrderId
            $buyerText = Buyer-Text $t.BuyerId
            $whoText = "$($t.Name)（复用已有票，不是本次创建）"
        }
        elseif ($createdInfo.ContainsKey($key)) {
            $c = $createdInfo[$key]
            $depart = $c.Depart; $price = $c.Price; $seatNo = $c.SeatNo; $seatId = $c.SeatId
            $schedId = $c.ScheduleId; $ticketId = $c.TicketId; $orderId = $c.OrderId
            $buyerText = $c.BuyerText
            $whoText = $identity.Name
        }
        else {
            $s = $p.Schedule
            $depart = $s.Depart; $price = $s.Price; $seatNo = $s.SeatNo; $seatId = $s.SeatId
            $schedId = $s.Id; $ticketId = '（待写入）'; $orderId = '（待写入）'
            $buyerText = "下单账号 $($p.Buyer.Username)(id $($p.Buyer.Id))"
            $whoText = $identity.Name
        }
        $fee = [Math]::Round($price * $LateDeductRatio, 2, [MidpointRounding]::AwayFromZero)
        $net = [Math]::Round($price * (1 - $LateDeductRatio), 2, [MidpointRounding]::AwayFromZero)
        $margin = [int][Math]::Round(($depart - $startMoment).TotalMinutes)
        Say ""
        Say ("  [{0}] {1}   班次 {2}  发船 {3}  距开始 {4} 分钟  座位 {5}(id {6})  票价 {7}" -f $key, $identity.Demo, $schedId, (Fmt $depart), $margin, $seatNo, $seatId, (Money $price))
        Say ("      ticket={0}  order={1}  {2}  乘客={3}" -f $ticketId, $orderId, $buyerText, $whoText)
        switch ($key) {
            'a' {
                Say ("      屏幕应显示：全额退 {0}（手续费 0.00）" -f (Money $price))
                Say ("      截止：必须严格早于 {0}（发船前 120 分钟），晚于它就变成扣 20%" -f (Fmt $depart.AddMinutes(-$FullRefundMinutes)))
            }
            'b' {
                Say ("      屏幕应显示：手续费 {0}  实退 {1}" -f (Money $fee), (Money $net))
                Say ("      窗口：{0} 起到 {1} 止（发船后退票会被拒：发船后不能退票）" -f (Fmt $depart.AddMinutes(-$FullRefundMinutes)), (Fmt $depart))
            }
            'c' {
                Say ("      屏幕应显示：距发船不足或等于 1 小时，不能改签（退票仍可办理）；后端 409 的原文是「距发船不足 1 小时，不能改签」")
                Say ("      窗口：{0} 起到 {1} 止；早于它改签会成功，演示就废了" -f (Fmt $depart.AddMinutes(-$RebookMinutes)), (Fmt $depart))
                if ($rebookTarget) {
                    Say ("      改签目标填：班次 {0}（发船 {1}，票价 {2}），座位 {3}(id {4})" -f $rebookTarget.Id, (Fmt $rebookTarget.Depart), (Money $rebookTarget.Price), $rebookTarget.SeatNo, $rebookTarget.SeatId)
                }
            }
            'd' {
                Say ("      售票员 seller1 的业绩：total_orders +1，total_tickets +1，total_revenue +{0}" -f (Money $price))
                Say ("      这张票没有演示窗口：它的作用是给售票员业绩 +1，也是退票历史演示的现成素材；" + [Environment]::NewLine + "      要演退票历史就现场退掉它，不演就留着。别在业绩演示之前退，否则 +1 的记录会跟着变。")
            }
        }
    }
    Say ""
    Say "==== 价格对照（扣 20% 时的屏幕数字）===="
    foreach ($pp in @(130.00, 155.00, 225.00, 220.00)) {
        $pfee = [Math]::Round($pp * $LateDeductRatio, 2, [MidpointRounding]::AwayFromZero)
        $pnet = [Math]::Round($pp * (1 - $LateDeductRatio), 2, [MidpointRounding]::AwayFromZero)
        Say ("  票价 {0}：全额退 → 手续费 0.00 实退 {0}；扣 20% → 手续费 {1} 实退 {2}" -f (Money $pp), (Money $pfee), (Money $pnet))
    }
    Say ""
    Say "==== 提前 / 推迟容忍（以 -Start 为准）===="
    $bDepart = if ($plan['b'].Existing) { $plan['b'].Ticket.Depart } else { $plan['b'].Schedule.Depart }
    $cDepart = if ($plan['c'].Existing) { $plan['c'].Ticket.Depart } else { $plan['c'].Schedule.Depart }
    $bMargin = [int][Math]::Round(($bDepart - $startMoment).TotalMinutes)
    $cMargin = [int][Math]::Round(($cDepart - $startMoment).TotalMinutes)
    Say ("  扣 20% 票：发船在开始后 {0} 分钟。提前开始最多 {1} 分钟仍扣费（再早就变全额退）；推迟最晚到 {2}（发船时刻）" -f $bMargin, ($FullRefundMinutes - $bMargin), (Fmt $bDepart))
    $cEarly = $RebookMinutes - $cMargin
    if ($cEarly -le 0) {
        Say ("  改签票：发船在开始后 {0} 分钟，正好卡在 60 分钟线上。答辩只要提前 1 分钟开始，改签就会成功，演示作废；请换一个 -Start。" -f $cMargin)
    }
    else {
        Say ("  改签票：发船在开始后 {0} 分钟。提前开始最多 {1} 分钟仍会被拒（再早改签会成功）；推迟不受限（发船后仍报同一条）" -f $cMargin, $cEarly)
    }
}

# ---------------------------------------------------------------- 前置检查
Say "==== defense-seed.ps1 ===="
$DbPassword = $env:DB_PASSWORD
if ([string]::IsNullOrEmpty($DbPassword)) {
    # start.cmd creates the local instance with an empty root password, so an empty
    # value is a valid setup, not a mistake. It must still be an explicit opt-in:
    # forgetting to set the variable on a password-protected machine must fail loudly.
    if ($env:DB_PASSWORD_ALLOW_EMPTY -eq '1') {
        $DbPassword = ''
        Say "==== 警告：DB_PASSWORD 为空且 DB_PASSWORD_ALLOW_EMPTY=1，按空密码连接。 ===="
    } else {
        Say "拒绝执行：环境变量 DB_PASSWORD 未设置。"
        Say "          如果这台机器的数据库确实是 root 空密码（start.cmd 自建实例的默认），"
        Say "          请显式加上 DB_PASSWORD_ALLOW_EMPTY=1 再运行。"
        exit 2
    }
}
if ($env:DB_HOST -and $env:DB_HOST -ne $DbHost) {
    Say "拒绝执行：DB_HOST=$($env:DB_HOST)，本脚本只允许 $DbHost。"
    exit 2
}
if ($env:DB_PORT -and [int]$env:DB_PORT -ne $DbPort) {
    Say "拒绝执行：DB_PORT=$($env:DB_PORT)，本脚本只允许 $DbPort。"
    exit 2
}

try {
    $startFormats = [string[]]@('yyyy-MM-dd HH:mm', 'yyyy-MM-dd HH:mm:ss', 'yyyy/MM/dd HH:mm', 'yyyy/MM/dd HH:mm:ss', 'yyyy-MM-ddTHH:mm')
    $startMoment = [datetime]::ParseExact($Start.Trim(), $startFormats,
        [System.Globalization.CultureInfo]::InvariantCulture, [System.Globalization.DateTimeStyles]::None)
}
catch {
    Say "拒绝执行：-Start 无法解析：$Start（示例 2026-12-17 09:30）。"
    exit 2
}

foreach ($id in $Identities.Values) {
    $id | Add-Member -NotePropertyName IdCard -NotePropertyValue ($id.Base17 + (Get-IdCardCheckDigit $id.Base17))
    if (-not (Test-IdCard $id.IdCard)) {
        Say "拒绝执行：演示身份证校验位自检失败：$($id.Name) $($id.IdCard)"
        exit 2
    }
}

if (-not (Test-Path -LiteralPath $WorkDir)) { New-Item -ItemType Directory -Path $WorkDir -Force | Out-Null }

# ---------------------------------------------------------------- 连接自检 + 库内时钟
try {
    $selfRows = Invoke-MySql "SELECT CONCAT(@@port, '|', DATABASE());"
    $nowRows = Invoke-MySql "SELECT NOW();"
}
catch {
    Say "拒绝执行：数据库连接失败（只允许 $DbHost`:$DbPort/$DbName）："
    Say "  $($_.Exception.Message)"
    exit 2
}
$parts = $selfRows[0].Split('|')
if ([int]$parts[0] -ne $DbPort -or $parts[1] -ne $DbName) {
    Say "拒绝执行：连接到了 $($parts[0])/$($parts[1])，不是 $DbPort/$DbName。"
    exit 2
}
$dbNow = Parse-DbDateTime $nowRows[0]
Say "数据库：$DbHost`:$DbPort/$DbName   库内时间：$(Fmt $dbNow)"
Say "计划开始时刻（-Start）：$(Fmt $startMoment)"
if ($startMoment -le $dbNow) {
    Say "拒绝执行：-Start 早于库内当前时间，时间窗口已经过去。"
    exit 3
}

# ---------------------------------------------------------------- 读取现状
$schedRows = Invoke-MySql @"
SELECT CONCAT(s.id, '|', s.route_id, '|', s.depart_time, '|', s.price, '|',
              (SELECT COUNT(*) FROM seat se WHERE se.schedule_id = s.id AND se.seat_status = '可选' AND se.order_id IS NULL), '|',
              (SELECT COUNT(*) FROM orders o WHERE o.schedule_id = s.id), '|',
              (SELECT COUNT(*) FROM ticket t WHERE t.schedule_id = s.id), '|',
              IFNULL((SELECT se.id FROM seat se WHERE se.schedule_id = s.id AND se.seat_status = '可选' AND se.order_id IS NULL ORDER BY se.id LIMIT 1), 0), '|',
              IFNULL((SELECT se.seat_no FROM seat se WHERE se.schedule_id = s.id AND se.seat_status = '可选' AND se.order_id IS NULL ORDER BY se.id LIMIT 1), ''))
  FROM schedule s
 WHERE s.status = '售票中' AND s.deleted = 0 AND s.depart_time > NOW()
 ORDER BY s.depart_time, s.id;
"@

$schedules = @()
foreach ($r in $schedRows) {
    $f = $r.Split('|')
    $schedules += [pscustomobject]@{
        Id          = [int64]$f[0]
        RouteId     = [int64]$f[1]
        Depart      = (Parse-DbDateTime $f[2])
        Price       = [decimal]$f[3]
        FreeSeats   = [int]$f[4]
        OrderCount  = [int]$f[5]
        TicketCount = [int]$f[6]
        SeatId      = [int64]$f[7]
        SeatNo      = $f[8]
    }
}

$paidRows = Invoke-MySql @"
SELECT CONCAT(t.id, '|', t.order_id, '|', t.schedule_id, '|', t.seat_id, '|', t.passenger_name, '|',
              t.id_card, '|', t.phone, '|', t.price, '|', o.passenger_id, '|', IFNULL(o.seller_id, 0), '|',
              s.depart_time, '|', s.route_id, '|', (SELECT se.seat_no FROM seat se WHERE se.id = t.seat_id))
  FROM ticket t
  JOIN orders o ON o.id = t.order_id
  JOIN schedule s ON s.id = t.schedule_id
 WHERE t.status = '已支付' AND o.status = '已支付'
   AND s.status = '售票中' AND s.deleted = 0 AND s.depart_time > NOW()
 ORDER BY t.id;
"@

$paidTickets = @()
foreach ($r in $paidRows) {
    $f = $r.Split('|')
    $paidTickets += [pscustomobject]@{
        TicketId    = [int64]$f[0]
        OrderId     = [int64]$f[1]
        ScheduleId  = [int64]$f[2]
        SeatId      = [int64]$f[3]
        Name        = $f[4]
        IdCard      = $f[5]
        Phone       = $f[6]
        Price       = [decimal]$f[7]
        BuyerId     = [int64]$f[8]
        SellerId    = [int64]$f[9]
        Depart      = (Parse-DbDateTime $f[10])
        RouteId     = [int64]$f[11]
        SeatNo      = $f[12]
    }
}

$activeRows = Invoke-MySql "SELECT CONCAT(t.schedule_id, '|', t.id_card) FROM ticket t WHERE t.status IN ('已支付','已检票','已完成');"
$activePairs = @{}
foreach ($r in $activeRows) {
    $f = $r.Split('|')
    $activePairs["$($f[0])|$($f[1])"] = $true
}

$passengerRows = Invoke-MySql "SELECT CONCAT(u.id, '|', u.username, '|', u.name, '|', u.id_card, '|', u.phone) FROM user u WHERE u.role = 'PASSENGER' AND u.status = 'ACTIVE' ORDER BY u.id;"
$passengers = @()
foreach ($r in $passengerRows) {
    $f = $r.Split('|')
    $passengers += [pscustomobject]@{ Id = [int64]$f[0]; Username = $f[1]; Name = $f[2]; IdCard = $f[3]; Phone = $f[4] }
}
if ($passengers.Count -lt 1) {
    Say "拒绝执行：user 表里没有可用的 PASSENGER 账号。"
    exit 3
}

$sellerRows = Invoke-MySql "SELECT CONCAT(u.id, '|', u.username, '|', u.name) FROM user u WHERE u.username = 'seller1' AND u.role = 'SELLER' AND u.status = 'ACTIVE';"
if ($sellerRows.Count -lt 1) {
    Say "拒绝执行：找不到 seller1（SELLER / ACTIVE）。"
    exit 3
}
$sf = $sellerRows[0].Split('|')
$seller1 = [pscustomobject]@{ Id = [int64]$sf[0]; Username = $sf[1]; Name = $sf[2] }

$buyerMain = $passengers[0]                    # 最小 id 的乘客账号：a / b / c 用它下单
$buyerSeller = $passengers[$passengers.Count - 1]   # 最大 id 的乘客账号：售票员单用它

# ---------------------------------------------------------------- 时间窗口
$winA = $startMoment.AddMinutes($MarginMinutes)
$winBLow = $startMoment
$winBHigh = $startMoment.AddMinutes($FullRefundMinutes)
$winCLow = $startMoment
$winCHigh = $startMoment.AddMinutes($RebookMinutes)

function In-WindowA { param($depart) return ($depart -ge $winA) }
function In-WindowB { param($depart) return ($depart -gt $winBLow -and $depart -lt $winBHigh) }
function In-WindowC { param($depart) return ($depart -gt $winCLow -and $depart -le $winCHigh) }

# ---------------------------------------------------------------- 已存在检测（重复运行不再创建）
$plan = [ordered]@{}
$usedScheduleIds = New-Object System.Collections.ArrayList
$problems = New-Object System.Collections.ArrayList

function Find-Existing {
    param([string] $IdCard, [scriptblock] $Window)
    $hit = $paidTickets | Where-Object { $_.IdCard -eq $IdCard -and (& $Window $_.Depart) } | Select-Object -First 1
    return $hit
}

# a：优先本脚本自己的演示乘客，其次任意一张已支付票（班次 45 上那张预置票）
$otherIdCards = @($Identities.b.IdCard, $Identities.c.IdCard, $Identities.d.IdCard)
$aOwn = Find-Existing $Identities.a.IdCard { param($d) In-WindowA $d }
if ($aOwn) {
    $plan['a'] = [pscustomobject]@{ Role = 'a'; Existing = $true; Ticket = $aOwn }
    [void]$usedScheduleIds.Add($aOwn.ScheduleId)
}
else {
    $aAny = $paidTickets | Where-Object {
        (In-WindowA $_.Depart) -and ($otherIdCards -notcontains $_.IdCard) -and ($_.OrderId -ne 1) -and ($_.OrderId -ne 2)
    } | Select-Object -First 1
    if ($aAny) {
        $plan['a'] = [pscustomobject]@{ Role = 'a'; Existing = $true; Ticket = $aAny }
        [void]$usedScheduleIds.Add($aAny.ScheduleId)
    }
}

foreach ($key in @('b', 'c', 'd')) {
    $hit = Find-Existing $Identities[$key].IdCard { param($d)
        switch ($key) { 'b' { In-WindowB $d } 'c' { In-WindowC $d } 'd' { In-WindowA $d } }
    }
    if ($hit) {
        $plan[$key] = [pscustomobject]@{ Role = $key; Existing = $true; Ticket = $hit }
        [void]$usedScheduleIds.Add($hit.ScheduleId)
    }
}

# ---------------------------------------------------------------- 为缺失的演示选班次
$cleanSchedules = $schedules | Where-Object { $_.OrderCount -eq 0 -and $_.TicketCount -eq 0 -and $_.FreeSeats -gt 0 }

function Pick-Schedule {
    param([scriptblock] $Window, [scriptblock] $Score, [string] $Role)
    $cands = $cleanSchedules | Where-Object {
        (& $Window $_.Depart) -and ($usedScheduleIds -notcontains $_.Id)
    }
    if (-not $cands) { return $null }
    $best = $cands | Sort-Object -Property @{ Expression = { & $Score $_.Depart } }, @{ Expression = { $_.Id } } | Select-Object -First 1
    return $best
}

$assignOrder = @('c', 'b', 'a', 'd')
foreach ($key in $assignOrder) {
    if ($plan.Contains($key)) { continue }
    $identity = $Identities[$key]
    switch ($key) {
        'c' {
            $target = $startMoment.AddMinutes($IdealRebookMin)
            $sched = Pick-Schedule { param($d) In-WindowC $d } { param($d) [Math]::Abs(($d - $target).TotalMinutes) } 'c'
            $ideal = "理想 $IdealRebookMin~$IdealRebookMax 分钟"
        }
        'b' {
            $target = $startMoment.AddMinutes(90)
            $sched = Pick-Schedule { param($d) In-WindowB $d } { param($d) [Math]::Abs(($d - $target).TotalMinutes) } 'b'
            $ideal = "理想 $IdealDeductMin~$IdealDeductMax 分钟"
        }
        'a' {
            $sched = Pick-Schedule { param($d) In-WindowA $d } { param($d)
                # 优先开始当天最晚的一班，其次更晚日期里最早的一班
                $sameDay = ($d.Date -eq $startMoment.Date)
                if ($sameDay) { return -1 * $d.Ticks } else { return [double]$d.Ticks }
            } 'a'
            $ideal = "至少提前 $MarginMinutes 分钟"
        }
        'd' {
            $sched = Pick-Schedule { param($d) In-WindowA $d } { param($d) $d.Ticks } 'd'
            $ideal = "至少提前 $MarginMinutes 分钟"
        }
    }
    if (-not $sched) {
        [void]$problems.Add("演示 $key（$($identity.Demo)）在 -Start 附近没有可用班次（$ideal）。")
        continue
    }
    if ($activePairs.ContainsKey("$($sched.Id)|$($identity.IdCard)")) {
        [void]$problems.Add("演示 $key：乘客 $($identity.Name) 在班次 $($sched.Id) 上已有有效票（一人一票）。")
        continue
    }
    [void]$usedScheduleIds.Add($sched.Id)
    $buyer = if ($key -eq 'd') { $buyerSeller } else { $buyerMain }
    $seller = if ($key -eq 'd') { $seller1 } else { $null }
    $plan[$key] = [pscustomobject]@{
        Role = $key; Existing = $false; Schedule = $sched; Identity = $identity
        Buyer = $buyer; Seller = $seller
    }
}

# ---------------------------------------------------------------- 改签演示的合法目标班次
$rebookTarget = $null
$cPlan = $plan['c']
if ($cPlan -and -not $cPlan.Existing) {
    $origin = $cPlan.Schedule
    $cands = $schedules | Where-Object {
        $_.RouteId -eq $origin.RouteId -and (In-WindowA $_.Depart) -and ($usedScheduleIds -notcontains $_.Id) -and $_.FreeSeats -gt 0
    } | Where-Object { -not $activePairs.ContainsKey("$($_.Id)|$($Identities.c.IdCard)") }
    if ($cands) {
        $rebookTarget = $cands | Sort-Object -Property @{ Expression = { -1 * $_.Depart.Ticks } }, @{ Expression = { $_.Id } } | Select-Object -First 1
    }
    else {
        [void]$problems.Add("演示 c：航线 $($origin.RouteId) 上找不到可用的改签目标班次。")
    }
}
elseif ($cPlan -and $cPlan.Existing) {
    $originId = $cPlan.Ticket.ScheduleId
    $originRoute = $cPlan.Ticket.RouteId
    $cands = $schedules | Where-Object {
        $_.RouteId -eq $originRoute -and (In-WindowA $_.Depart) -and ($usedScheduleIds -notcontains $_.Id) -and $_.FreeSeats -gt 0
    } | Where-Object { -not $activePairs.ContainsKey("$($_.Id)|$($Identities.c.IdCard)") }
    if ($cands) {
        $rebookTarget = $cands | Sort-Object -Property @{ Expression = { -1 * $_.Depart.Ticks } }, @{ Expression = { $_.Id } } | Select-Object -First 1
    }
    if (-not $rebookTarget) {
        Say "提示：演示 c 的原班次航线上没有可推荐的改签目标，请现场在同航线售票中班次里挑一班。"
    }
}

if ($problems.Count -gt 0) {
    Say ""
    Say "==== 计划无法满足，未写入任何数据 ===="
    foreach ($p in $problems) { Say "  - $p" }
    Say "请换一个 -Start（例如比现在更早、且当天还有 60~110 分钟与 30~45 分钟后的班次）。"
    exit 3
}

# ---------------------------------------------------------------- 打印计划
Say ""
Say "==== 演示计划（-Start $(Fmt $startMoment)）===="
foreach ($key in @('a', 'b', 'c', 'd')) {
    $p = $plan[$key]
    $identity = $Identities[$key]
    if ($p.Existing) {
        $t = $p.Ticket
        Say ("  [{0}] {1}：复用已有票 ticket={2} order={3} 班次={4} 发船={5} 座位={6}(id {7}) 票价={8} 乘客={9}" -f $key, $identity.Demo, $t.TicketId, $t.OrderId, $t.ScheduleId, (Fmt $t.Depart), $t.SeatNo, $t.SeatId, (Money $t.Price), $t.Name)
    }
    else {
        $s = $p.Schedule
        $who = if ($p.Seller) { "售票员 $($p.Seller.Username)(id $($p.Seller.Id))" } else { '乘客自购' }
        Say ("  [{0}] {1}：将新建 班次={2} 发船={3} 座位={4}(id {5}) 票价={6} 乘客={7} 下单账号={8}(id {9}) {10}" -f $key, $identity.Demo, $s.Id, (Fmt $s.Depart), $s.SeatNo, $s.SeatId, (Money $s.Price), $identity.Name, $p.Buyer.Username, $p.Buyer.Id, $who)
    }
}
if ($rebookTarget) {
    Say ("  [c] 改签目标（现场照这个填）：班次={0} 发船={1} 航线={2} 票价={3} 可选座位={4}(id {5})" -f $rebookTarget.Id, (Fmt $rebookTarget.Depart), $rebookTarget.RouteId, (Money $rebookTarget.Price), $rebookTarget.SeatNo, $rebookTarget.SeatId)
}

# ---------------------------------------------------------------- [e] 退票历史（只读）
$refundRows = Invoke-MySql @"
SELECT CONCAT(t.id, '|', t.order_id, '|', s.depart_time, '|', t.passenger_name, '|', t.price, '|', IFNULL(t.refund_amount, 0), '|', IFNULL(t.refund_reason, ''), '|', IFNULL(t.refund_time, '')) FROM ticket t JOIN schedule s ON s.id = t.schedule_id WHERE t.status = '已退票' ORDER BY t.id;
"@
Say ""
Say "==== [e] 退票历史（只读检查）===="
if ($refundRows.Count -eq 0) {
    Say "  库里没有已退票票；本次也不创建：造一张已退票票要同时改订单总额和座位状态，风险大于收益。"
    Say "  现场把 [d] 那张票退掉，退票历史立刻有内容。"
}
else {
    Say ("  库里已有 {0} 张已退票票，退票历史演示不需要额外准备，本次不创建：" -f $refundRows.Count)
    foreach ($r in ($refundRows | Select-Object -First 5)) {
        $f = $r.Split('|')
        Say ("    ticket={0} 订单={1} 发船={2} 乘客={3} 票价={4} 实退={5} 原因={6} 退票时间={7}" -f $f[0], $f[1], $f[2], $f[3], $f[4], $f[5], $f[6], $f[7])
    }
    if ($refundRows.Count -gt 5) { Say ("    …… 另有 {0} 张" -f ($refundRows.Count - 5)) }
}

$toCreate = @('a', 'b', 'c', 'd') | Where-Object { -not $plan[$_].Existing }
if ($toCreate.Count -eq 0) {
    Say ""
    Say "==== 四个演示数据都已存在，未创建任何数据，也未做备份 ===="
    Show-Summary
    exit 0
}

# ---------------------------------------------------------------- 备份
$stamp = $dbNow.ToString('yyyyMMdd-HHmmss')
$backup = Join-Path $WorkDir "ferry_system-before-$stamp.sql"
Say ""
Say "==== 备份 ferry_system → $backup ===="
try {
    Invoke-MySqlDump $backup
}
catch {
    Say "拒绝写入：备份失败：$($_.Exception.Message)"
    exit 4
}
if (-not (Test-Path -LiteralPath $backup)) {
    Say "拒绝写入：备份文件不存在。"
    exit 4
}
$backupInfo = Get-Item -LiteralPath $backup
$backupText = [System.IO.File]::ReadAllText($backup, [System.Text.Encoding]::UTF8)
if ($backupInfo.Length -le 0) {
    Say "拒绝写入：备份文件为空。"
    exit 4
}
foreach ($needle in @('orders', 'ticket', 'seat')) {
    if ($backupText -notmatch $needle) {
        Say "拒绝写入：备份文件里找不到 $needle 表。"
        exit 4
    }
}
Say ("备份完成：{0} 字节" -f $backupInfo.Length)

# ---------------------------------------------------------------- 写入（单事务，任一校验失败整批回滚）
$guard = New-Object System.Collections.ArrayList
$body = New-Object System.Collections.ArrayList
[void]$guard.Add("(SELECT COUNT(*) FROM schedule s WHERE s.id = 0) = 0")

foreach ($key in $toCreate) {
    $p = $plan[$key]
    $s = $p.Schedule
    $id = $p.Identity
    $buyerId = $p.Buyer.Id
    $sellerSql = if ($p.Seller) { "$($p.Seller.Id)" } else { 'NULL' }
    [void]$guard.Add("(SELECT COUNT(*) FROM schedule s WHERE s.id = $($s.Id) AND s.status = '售票中' AND s.deleted = 0 AND s.depart_time > NOW()) = 1")
    [void]$guard.Add("(SELECT COUNT(*) FROM orders o WHERE o.schedule_id = $($s.Id)) = 0")
    [void]$guard.Add("(SELECT COUNT(*) FROM ticket t WHERE t.schedule_id = $($s.Id)) = 0")
    [void]$guard.Add("(SELECT COUNT(*) FROM seat se WHERE se.id = $($s.SeatId) AND se.schedule_id = $($s.Id) AND se.seat_status = '可选' AND se.order_id IS NULL) = 1")
    [void]$guard.Add("(SELECT COUNT(*) FROM ticket t WHERE t.schedule_id = $($s.Id) AND t.id_card = '$($id.IdCard)' AND t.status IN ('已支付','已检票','已完成')) = 0")
    [void]$guard.Add("(SELECT COUNT(*) FROM user u WHERE u.id = $buyerId AND u.role = 'PASSENGER' AND u.status = 'ACTIVE') = 1")
    if ($p.Seller) {
        [void]$guard.Add("(SELECT COUNT(*) FROM user u WHERE u.id = $($p.Seller.Id) AND u.role = 'SELLER' AND u.status = 'ACTIVE') = 1")
    }
    [void]$body.Add(@"
-- [$key] $($id.Demo)
INSERT INTO orders (schedule_id, passenger_id, seller_id, total_amount, status, create_time, pay_time, expire_at)
SELECT s.id, $buyerId, $sellerSql, s.price, '已支付', NOW(), NOW(), NULL
  FROM schedule s WHERE s.id = $($s.Id) AND s.status = '售票中' AND s.deleted = 0 AND s.depart_time > NOW();
SET @oid_$key = LAST_INSERT_ID();
SELECT CASE WHEN (SELECT COUNT(*) FROM orders o WHERE o.id = @oid_$key AND o.schedule_id = $($s.Id) AND o.status = '已支付' AND o.total_amount = $($s.Price)) <> 1
            THEN (SELECT 1 UNION SELECT 2) ELSE 'order-$key-ok' END;
INSERT INTO ticket (order_id, schedule_id, seat_id, passenger_name, id_card, phone, price, status)
SELECT @oid_$key, s.id, $($s.SeatId), '$($id.Name)', '$($id.IdCard)', '$($id.Phone)', s.price, '已支付'
  FROM schedule s WHERE s.id = $($s.Id);
SELECT CASE WHEN (SELECT COUNT(*) FROM ticket t WHERE t.order_id = @oid_$key AND t.schedule_id = $($s.Id) AND t.seat_id = $($s.SeatId) AND t.id_card = '$($id.IdCard)' AND t.status = '已支付') <> 1
            THEN (SELECT 1 UNION SELECT 2) ELSE 'ticket-$key-ok' END;
UPDATE seat SET seat_status = '已售', lock_until = NULL, order_id = @oid_$key
 WHERE id = $($s.SeatId) AND schedule_id = $($s.Id) AND seat_status = '可选' AND order_id IS NULL;
SELECT CASE WHEN (SELECT COUNT(*) FROM seat se WHERE se.id = $($s.SeatId) AND se.schedule_id = $($s.Id) AND se.seat_status = '已售' AND se.order_id = @oid_$key) <> 1
            THEN (SELECT 1 UNION SELECT 2) ELSE 'seat-$key-ok' END;
"@)
}

$distinct = @()
for ($i = 0; $i -lt $toCreate.Count; $i++) {
    for ($j = $i + 1; $j -lt $toCreate.Count; $j++) {
        $distinct += "$($plan[$toCreate[$i]].Schedule.Id) <> $($plan[$toCreate[$j]].Schedule.Id)"
    }
}
if ($distinct.Count -gt 0) { [void]$guard.Add("($($distinct -join ' AND '))") }

$writeSql = @"
START TRANSACTION;
SELECT CASE WHEN NOT ($($guard -join "`n  AND ")) THEN (SELECT 1 UNION SELECT 2) ELSE 'guard-ok' END;
$($body -join "`n")
COMMIT;
"@

Say ""
Say "==== 写入（单事务）===="
try {
    $marks = Invoke-MySql $writeSql
}
catch {
    Say "写入失败，事务已回滚：$($_.Exception.Message)"
    exit 5
}
foreach ($key in $toCreate) {
    foreach ($m in @("order-$key-ok", "ticket-$key-ok", "seat-$key-ok")) {
        if ($marks -notcontains $m) {
            Say "写入校验失败：缺少标记 $m，请人工核对数据库。"
            exit 5
        }
    }
}
Say ("写入完成，标记：{0}" -f (($marks | Where-Object { $_ -like '*ok' }) -join ' '))

# ---------------------------------------------------------------- 读回证明
Say ""
Say "==== 读回证明 ===="
$verifyIds = ($toCreate | ForEach-Object { "'$($Identities[$_].IdCard)'" }) -join ','
$verifyRows = Invoke-MySql @"
SELECT CONCAT(t.id, '|', t.order_id, '|', t.schedule_id, '|', s.depart_time, '|', t.seat_id, '|', se.seat_no, '|',
              se.seat_status, '|', IFNULL(se.order_id, 0), '|', t.passenger_name, '|', t.id_card, '|', t.price, '|',
              t.status, '|', o.status, '|', o.total_amount, '|', o.passenger_id, '|', IFNULL(o.seller_id, 0), '|',
              IFNULL(o.pay_time, 'NULL'))
  FROM ticket t
  JOIN orders o ON o.id = t.order_id
  JOIN schedule s ON s.id = t.schedule_id
  JOIN seat se ON se.id = t.seat_id
 WHERE t.id_card IN ($verifyIds) AND t.status = '已支付'
 ORDER BY t.id;
"@
foreach ($r in $verifyRows) {
    $f = $r.Split('|')
    Say ("  ticket={0} order={1} 班次={2} 发船={3} 座位={4}(id {5}) 座位状态={6} 座位订单={7} 乘客={8} 票价={9} 票状态={10} 单状态={11} 总额={12} 下单人id={13} 售票员id={14} pay_time={15}" -f $f[0], $f[1], $f[2], $f[3], $f[5], $f[4], $f[6], $f[7], $f[8], $f[10], $f[11], $f[12], $f[13], $f[14], $f[15], $f[16])
    $role = ($Identities.Values | Where-Object { $_.IdCard -eq $f[9] }).Key
    if ($role) {
        $createdInfo[$role] = [pscustomobject]@{
            TicketId  = [int64]$f[0]
            OrderId   = [int64]$f[1]
            ScheduleId = [int64]$f[2]
            Depart    = (Parse-DbDateTime $f[3])
            SeatId    = [int64]$f[4]
            SeatNo    = $f[5]
            Price     = [decimal]$f[10]
            BuyerText = (Buyer-Text ([int64]$f[14]))
        }
    }
}

Show-Summary
exit 0

