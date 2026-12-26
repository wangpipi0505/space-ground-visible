# STK02 环境冒烟：STK 11 COM 最小验证（2026-12-26 晚，引擎复核通过后的收口实证）
# 链路严格采用会话主控 2026-12-26 实测复核过的成功路径（交付目录 probe-stk-*）：
#   Visible=true 启动 -> Connect 'New / Scenario' -> 对象模型 Children.New 建对象
#   （枚举值用 probe-stk-enum.vbs 的经验发现模式：试建后读 ClassName 回验）
#   -> GetAccessToObject().ComputeAccess() 取 ACCESS-COUNT -> 验证后关闭 STK 进程。
# 不使用 Connect 'New / Satellite'、'SetState'、'GetConnectors'（主控复核均失败，见 00-测试方案.md STK 自动化路径节）。
$ErrorActionPreference = 'Continue'
$log = New-Object System.Collections.Generic.List[string]
function Log($m) { $line = ("{0} {1}" -f (Get-Date -Format 'HH:mm:ss'), $m); $log.Add($line); Write-Host $line }

# 记录冒烟前已存在的 AgUiApplication 进程，收尾只清理本次新拉起的
$preExisting = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ("pre-existing AgUiApplication PIDs: " + (($preExisting -join ',')))

$sw = [System.Diagnostics.Stopwatch]::StartNew()
$result = [ordered]@{ timestampUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
$exitCode = 1
try {
    # step1 COM 创建 + Visible=true
    $app = New-Object -ComObject STK11.Application
    $app.Visible = $true
    Log ("step1: COM created in {0:N1}s, Visible=true" -f $sw.Elapsed.TotalSeconds)
    Start-Sleep -Seconds 10
    $proc = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue
    Log ("step1: AgUiApplication alive=" + [bool]$proc + " title=[" + (($proc | Where-Object { $_.MainWindowTitle -ne '' } | Select-Object -First 1).MainWindowTitle) + "]")
    $result.stkProcess = 'AgUiApplication'
    $result.processAlive = [bool]$proc
    $v = ''
    try { $v = [string]$app.Version } catch { }
    Log ("step1: Version='{0}'" -f $v)
    $result.stkVersion = $v

    # step2 Connect 建 scenario（主控复核成功路径）
    $root = $app.Personality2
    $root.ExecuteCommand('New / Scenario Stk02Smoke') | Out-Null
    Start-Sleep -Seconds 3
    $sc = $root.CurrentScenario
    Log ("step2: SCENARIO={0}" -f $sc.InstanceName)
    $result.scenario = $sc.InstanceName

    # step3 对象模型建对象：经验发现枚举值（0..31 试建后读 ClassName 回验）
    $satEnum = -1; $facEnum = -1
    $enumMap = @{}
    for ($e = 0; $e -le 31; $e++) {
        try {
            $sc.Children.New($e, ('TryObj{0}' -f $e)) | Out-Null
            $child = $sc.Children.GetItemByName(('TryObj{0}' -f $e))
            if ($null -ne $child) {
                $cn = $child.ClassName
                if (-not $enumMap.ContainsKey($e)) { $enumMap[$e] = $cn }
                Log ("step3: ENUM {0} = {1}" -f $e, $cn)
                if ($cn -eq 'Satellite' -and $satEnum -lt 0) { $satEnum = $e }
                if ($cn -eq 'Facility' -and $facEnum -lt 0) { $facEnum = $e }
            }
        } catch { }
    }
    Log ("step3: SAT-ENUM={0} FAC-ENUM={1}" -f $satEnum, $facEnum)
    $result.satEnum = $satEnum
    $result.facEnum = $facEnum
    $result.enumMap = $enumMap

    if ($satEnum -lt 0) { throw 'satellite enum value not discovered' }

    # step4 建两颗卫星（对象模型）
    $sat1 = $sc.Children.New($satEnum, 'Sat1')
    $sat2 = $sc.Children.New($satEnum, 'Sat2')
    Log 'step4: Sat1/Sat2 created via object model'
    if ($facEnum -ge 0) {
        $sc.Children.New($facEnum, 'Fac1') | Out-Null
        Log 'step4: Fac1 created via object model (场景2 Facility 枚举可用)'
    }
    $result.objectsCreated = @('Sat1', 'Sat2', 'Fac1')

    # step5 ComputeAccess（主控复核 ACCESS-COUNT=1）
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

# 收尾：正常 Quit，再清理本次新拉起的进程（含残留 AgUiApplication）
try { if ($app) { $app.Quit() } ; Log 'step6: Quit issued' } catch { Log ("step6: Quit failed: " + $_.Exception.Message) }
Start-Sleep -Seconds 8
$left = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Where-Object { $preExisting -notcontains $_.Id }
if ($left) {
    $left | Stop-Process -Force
    Log ("step6: killed spawned AgUiApplication PIDs: " + (($left | Select-Object -ExpandProperty Id) -join ','))
} else {
    Log 'step6: no spawned AgUiApplication remains'
}

$result | ConvertTo-Json -Depth 4 | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke-result.json') -Encoding utf8
$log | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke.log') -Encoding utf8
exit $exitCode
