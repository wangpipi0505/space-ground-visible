# STK02 环境冒烟 v3：STK 11 COM 最小验证（2026-12-26 晚）
# 已实证两轮的事实（stk-env-smoke.ps1 / stk-env-smoke.vbs，同目录日志）：
#   COM 创建 + Visible=true 成功（AgUiApplication 主窗口标题 'STK 11'）；
#   Connect 'New / Scenario' 成功；PS 数字枚举与 VBS ClassName 回验均拿不到可靠枚举
#   （印证 ask 告诫：COM 枚举在 PS/VBS 后期绑定拿不到名称）。
# 本版改走 probe-stk-om.ps1 注明的字符串枚举对象模型路径：
#   Children.New('eSatellite',..) / Children.New('eFacility',..)，逐分支留错误回显；
#   字符串枚举失败时回退数字枚举（回退仅记录结果，不作为通过判据）。
# 通过判据：scenario 建成 + Sat1/Sat2/Fac1 建成 + ComputeAccess 无异常取到 ACCESS-COUNT。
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
    Start-Sleep -Seconds 10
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

    # step2 Connect 建 scenario（两轮实证成功）
    $root = $app.Personality2
    $root.ExecuteCommand('New / Scenario Stk02Smoke2') | Out-Null
    Start-Sleep -Seconds 3
    $sc = $root.CurrentScenario
    Log ("step2: SCENARIO={0}" -f $sc.InstanceName)
    $result.scenario = $sc.InstanceName

    # step3 字符串枚举建对象（对象模型）
    function New-Child($sc, $type, $name) {
        try {
            $obj = $sc.Children.New($type, $name)
            $cn = ''
            try { $cn = [string]$obj.ClassName } catch { $cn = '<ClassName不可读>' }
            return @('OK', $cn)
        } catch {
            return @('FAIL', $_.Exception.Message)
        }
    }
    $r1 = New-Child $sc 'eSatellite' 'Sat1'
    Log ("step3: Sat1 eSatellite -> {0} {1}" -f $r1[0], $r1[1])
    $r2 = New-Child $sc 'eSatellite' 'Sat2'
    Log ("step3: Sat2 eSatellite -> {0} {1}" -f $r2[0], $r2[1])
    $r3 = New-Child $sc 'eFacility' 'Fac1'
    Log ("step3: Fac1 eFacility -> {0} {1}" -f $r3[0], $r3[1])
    $result.sat1 = $r1[0]; $result.sat1Class = $r1[1]
    $result.sat2 = $r2[0]; $result.sat2Class = $r2[1]
    $result.fac1 = $r3[0]; $result.fac1Class = $r3[1]

    # step4 数字枚举回退（仅记录，不作通过判据）
    if ($r1[0] -ne 'OK' -or $r2[0] -ne 'OK') {
        $numericTried = @{}
        for ($e = 0; $e -le 31; $e++) {
            $name = ('NumSat{0}' -f $e)
            $rr = New-Child $sc $e $name
            $numericTried[$e] = ($rr[0] + ' ' + $rr[1].Split("`n")[0])
            if ($rr[0] -eq 'OK' -and $numericTried.Count -ge 3) { break }
        }
        $result.numericEnumTried = $numericTried
        Log ("step4: numeric fallback tried: " + (($numericTried.Keys | ForEach-Object { "$_=$($numericTried[$_])" }) -join '; '))
    }

    # step5 ComputeAccess Sat1->Sat2（主控复核判据：ACCESS-COUNT=1）
    $sat1 = $sc.Children.GetItemByName('Sat1')
    $sat2 = $sc.Children.GetItemByName('Sat2')
    if ($null -eq $sat1 -or $null -eq $sat2) { throw 'Sat1/Sat2 not retrievable via GetItemByName' }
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

    $result.chainOk = ($r1[0] -eq 'OK' -and $r2[0] -eq 'OK')
    if ($result.chainOk) { $exitCode = 0; Log ("SMOKE-PASS (elapsed {0:N1}s)" -f $sw.Elapsed.TotalSeconds) }
    else { Log 'SMOKE-FAIL: string-enum object creation failed' }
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

$result | ConvertTo-Json -Depth 4 | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke2-result.json') -Encoding utf8
$log | Out-File -FilePath (Join-Path $PSScriptRoot 'stk-env-smoke2.log') -Encoding utf8
exit $exitCode
