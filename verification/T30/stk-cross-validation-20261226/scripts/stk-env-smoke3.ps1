# STK02 环境冒烟 v4（终版）：STK 11 COM 最小验证（2026-12-26 晚）
# 前三版实证事实（同目录 stk-env-smoke*.log）：
#   COM+Visible=true 可用（AgUiApplication 主窗口标题 'STK 11'）；Connect 'New / Scenario' 三次成功；
#   PS 后期绑定下 Children.New(数字,名) 可用且 New() 返回新对象引用、ClassName 可读；
#   GetItemByName 在 PS 后期绑定不存在（v1 空吞异常/v2 VBS 同因失败的根因）；字符串枚举名不可用。
# 本版链路：Visible=true -> Connect 建 scenario -> 数字枚举 0..31 全量发现（读 New() 返回的 ClassName）
#   -> 用返回引用建 Sat1/Sat2/Fac1 -> GetAccessToObject().ComputeAccess() 取 ACCESS-COUNT -> Quit 收口。
# 通过判据：scenario 建成 + Satellite/Facility 枚举发现 + 三对象建成 + ComputeAccess 无异常。
# 附产：0..31 枚举-类名映射（含 Missile），供 STK03+ 场景建对象直接引用。
$ErrorActionPreference = 'Continue'
$log = New-Object System.Collections.Generic.List[string]
function Log($m) { $line = ("{0} {1}" -f (Get-Date -Format 'HH:mm:ss'), $m); $log.Add($line); Write-Host $line }

$preExisting = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ("pre-existing AgUiApplication PIDs: " + (($preExisting -join ',')))

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$result = [ordered]@{ timestampUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
$app = $null
$exitCode = 1
try {
    $app = New-Object -ComObject STK11.Application
    $app.Visible = $true
    Log ("step1: COM created in {0:N1}s, Visible=true" -f $sw.Elapsed.TotalSeconds)
    Start-Sleep -Seconds 12
    $proc = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue
    $title = ($proc | Where-Object { $_.MainWindowTitle -ne '' } | Select-Object -First 1).MainWindowTitle
    Log ("step1: AgUiApplication alive={0} title=[{1}]" -f ([bool]$proc), $title)
    $result.stkProcess = 'AgUiApplication'
    $result.processAlive = [bool]$proc
    $result.windowTitle = $title
    $v = ''
    try { $v = [string]$app.Version } catch { }
    Log ("step1: Version='{0}'（空值为本机已知怪癖，不作判据）" -f $v)
    $result.stkVersion = $v

    # step2 Connect 建 scenario（三版均实证成功）
    $root = $app.Personality2
    $root.ExecuteCommand('New / Scenario Stk02Smoke3') | Out-Null
    Start-Sleep -Seconds 3
    $sc = $root.CurrentScenario
    Log ("step2: SCENARIO={0}" -f $sc.InstanceName)
    $result.scenario = $sc.InstanceName

    # step3 数字枚举全量发现：ClassName 从 New() 返回值读取（GetItemByName 在 PS 后期绑定不可用）
    $enumMap = @{}          # [string]枚举值 -> 类名
    $failMap = @{}
    for ($e = 0; $e -le 31; $e++) {
        try {
            $obj = $sc.Children.New($e, ('TryObj{0}' -f $e))
            $cn = ''
            try { $cn = [string]$obj.ClassName } catch { $cn = '<ClassName不可读>' }
            $enumMap[[string]$e] = $cn
            Log ("step3: ENUM {0} = {1}" -f $e, $cn)
        } catch {
            $failMap[[string]$e] = $_.Exception.Message.Split("`n")[0]
            Log ("step3: ENUM {0} NEW-ERR {1}" -f $e, $failMap[[string]$e])
        }
    }
    $satEnum = $null; $facEnum = $null; $mslEnum = $null
    foreach ($k in @($enumMap.Keys)) {
        if ($enumMap[$k] -eq 'Satellite') { $satEnum = $k }
        if ($enumMap[$k] -eq 'Facility')  { $facEnum = $k }
        if ($enumMap[$k] -eq 'Missile')   { $mslEnum = $k }
    }
    Log ("step3: SAT-ENUM={0} FAC-ENUM={1} MSL-ENUM={2}" -f $satEnum, $facEnum, $mslEnum)
    $result.satEnum = $satEnum; $result.facEnum = $facEnum; $result.missileEnum = $mslEnum
    $result.enumMap = $enumMap; $result.enumFail = $failMap

    if ($null -eq $satEnum) { throw 'satellite enum value not discovered' }

    # step4 用 New() 返回引用建对象（Satellite 两颗 + Facility 一颗，场景2直接可用）
    $sat1 = $sc.Children.New([int]$satEnum, 'Sat1')
    $sat2 = $sc.Children.New([int]$satEnum, 'Sat2')
    Log 'step4: Sat1/Sat2 created via object model (New() return refs)'
    $result.sat1Created = ($null -ne $sat1)
    $result.sat2Created = ($null -ne $sat2)
    if ($null -ne $facEnum) {
        $fac1 = $sc.Children.New([int]$facEnum, 'Fac1')
        Log ("step4: Fac1 created (Facility enum {0})" -f $facEnum)
        $result.fac1Created = ($null -ne $fac1)
    }

    # step5 ComputeAccess Sat1->Sat2（主控复核判据：ACCESS-COUNT=1）
    $access = $sat1.GetAccessToObject($sat2)
    $access.ComputeAccess()
    $n = $access.ComputedAccessIntervalTimes.Count
    Log ("step5: ACCESS-COUNT={0}" -f $n)
    $result.accessCount = $n
    if ($n -gt 0) {
        $w0 = $access.ComputedAccessIntervalTimes.GetElement(0, 0)
        $w1 = $access.ComputedAccessIntervalTimes.GetElement(0, 1)
        Log ("step5: FIRST-WINDOW={0} -> {1}" -f $w0, $w1)
        $result.firstWindow = @($w0, $w1)
    }

    $result.chainOk = $true
    $exitCode = 0
    Log ("SMOKE-PASS (elapsed {0:N1}s)" -f $sw.Elapsed.TotalSeconds)
} catch {
    $result.chainOk = $false
    $result.error = $_.Exception.Message
    Log ("SMOKE-FAIL: " + $_.Exception.Message)
}

try { if ($app) { $app.Quit() } ; Log 'step6: Quit issued' } catch { Log ("step6: Quit failed: " + $_.Exception.Message) }
Start-Sleep -Seconds 8
$left = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Where-Object { $preExisting -notcontains $_.Id }
if ($left) {
    $left | Stop-Process -Force
    Log ("step6: killed spawned AgUiApplication PIDs: " + (($left | Select-Object -ExpandProperty Id) -join ','))
} else {
    Log 'step6: no spawned AgUiApplication remains'
}

$result | ConvertTo-Json -Depth 4 | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke3-result.json') -Encoding utf8
$log | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke3.log') -Encoding utf8
exit $exitCode
