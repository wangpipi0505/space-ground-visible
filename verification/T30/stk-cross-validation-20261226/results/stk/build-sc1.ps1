# STK03 FINAL v2: scenario-1 build. Late-bound everywhere; typed cast ONLY for SGP4 CommonTasks (2-string AddSegsFromFile).
$ErrorActionPreference = 'Stop'
function Log($m) { Write-Output $m }
$PIA = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SAVEDIR = $DELIV + '\stk-save'
New-Item -ItemType Directory -Force -Path $SAVEDIR | Out-Null

try {
  $asmObj = [Reflection.Assembly]::LoadFrom("$PIA\AGI.STKObjects.Interop.dll")

  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Start-Sleep -Seconds 8
  $root = $app.Personality2
  $root.ExecuteCommand('New / Scenario Scenario1') | Out-Null
  Start-Sleep -Seconds 2
  $sc = $root.CurrentScenario
  $sc.SetTimePeriod('27 Dec 2026 00:00:00.000', '28 Dec 2026 00:00:00.000')
  Log 'PERIOD-SET'
  $tlev = Get-Content -Raw ($DELIV + '\tle\values.json') | ConvertFrom-Json

  function New-TleSat($name, $tleFile, $a2) {
    $sat = $sc.Children.New(18, $name)
    $sat.SetPropagatorType(4)   # ePropagatorSGP4
    $prop = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($sat.Propagator), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorSGP4'))
    $segs = $prop.Segments
    $seg = $segs.AddSeg()
    $base = $name -replace '_A[12]$', ''
    $v = $tlev.$base
    $seg.SSCNum = $v.ssc
    $seg.RevNumber = 1
    $seg.Epoch = [double]$v.epoch
    $seg.Inclination = [double]$v.incDeg
    $seg.RAAN = [double]$v.raanDeg
    $seg.Eccentricity = [double]$v.ecc
    $seg.ArgOfPerigee = [double]$v.argpDeg
    $seg.MeanAnomaly = [double]$v.maDeg
    $seg.MeanMotion = [double]$v.mmRevDay * 0.0041666667   # rev/day -> deg/s (STK segment property unit)
    $seg.MeanMotionDot = 0.0   # SGP4 does not use ndot (matches software SGP4)
    $seg.BStar = [double]$v.bstar
    $prop.UseScenarioAnalysisTime = $true
    $prop.Step = 60.0
    $prop.Propagate()
    if ($a2) {
      $ac = $sat.AccessConstraints
      $rc = $ac.AddConstraint(34)  # eCstrRange (typed enum value)
      $rc.EnableMin = $true; $rc.Min = 500.0; $rc.EnableMax = $true; $rc.Max = 12000.0
      $ec = $ac.AddConstraint(14)  # eCstrElevationAngle
      $ec.EnableMin = $true; $ec.Min = -60.0; $ec.EnableMax = $true; $ec.Max = 60.0
      $wc = $ac.AddConstraint(3)   # eCstrAngularRate
      $wc.EnableMin = $false; $wc.EnableMax = $true; $wc.Max = 0.3
      $scx = $ac.AddConstraint(29) # eCstrLOSSunExclusion
      $scx.Angle = 30.0
    }
    return $sat
  }

  $tles = @{
    'OB_B_A2'    = 'OB_B.tle'; 'OB_A_A2' = 'OB_A.tle'; 'CZ8A_RB_A2' = 'CZ8A_RB.tle'
    'OB_H_A2'    = 'OB_H.tle'; 'OB_G_A2' = 'OB_G.tle'; 'OB_B_A1'  = 'OB_B.tle'
  }
  foreach ($k in $tles.Keys) {
    try { $null = New-TleSat $k ($DELIV + '\tle\' + $tles[$k]) ($k -ne 'OB_B_A1'); Log ('SAT-OK ' + $k) }
    catch { Log ('SAT-FAIL ' + $k + ': ' + $_.Exception.Message) }
  }
  try {
    $sat1 = $sc.Children.Item('OB_B_A1')
    $ac = $sat1.AccessConstraints
    $rc = $ac.AddConstraint(34)
    $rc.EnableMin = $true; $rc.Min = 1000.0; $rc.EnableMax = $true; $rc.Max = 4000.0
    $ec = $ac.AddConstraint(14)
    $ec.EnableMin = $true; $ec.Min = -4.0; $ec.EnableMax = $true; $ec.Max = 60.0
    $wc = $ac.AddConstraint(3)
    $wc.EnableMin = $false; $wc.EnableMax = $true; $wc.Max = 0.3
    $scx = $ac.AddConstraint(29)
    $scx.Angle = 90.0
    Log 'A1-CSTR-OK'
  } catch { Log ('A1-CSTR-FAIL: ' + $_.Exception.Message) }

  $tgts = @('TGT_ELECTRON_KICK_STAGE_R_B_2','TGT_SOYUZ_MS_29_151','TGT_COSMOS_2609_1209','TGT_SL_4_R_B_1210',
            'TGT_CARBSAR_2397','TGT_COSMOS_970_DEB_4436','TGT_COSMOS_970_DEB_4447','TGT_AAC_AIS_SAT3_8639',
            'TGT_AAC_HSI_SAT2_10019','TGT_ONEWEB_0552_10539')
  foreach ($t in $tgts) {
    try { $null = New-TleSat $t ($DELIV + '\tle\' + $t + '.tle') $false; Log ('TGT-OK ' + $t) }
    catch { Log ('TGT-FAIL ' + $t + ': ' + $_.Exception.Message) }
  }

  $facs = @(
    @('ST_KASHI', 39.47, 75.99, 1.29), @('ST_TAIYUAN', 37.87, 112.55, 0.8),
    @('ST_XIAN', 34.26, 108.94, 0.4), @('ST_SANYA', 18.25, 109.51, 0.007)
  )
  foreach ($f in $facs) {
    try {
      $fac = $sc.Children.New(8, $f[0])
      $fac.Position.AssignGeodetic([double]$f[1], [double]$f[2], [double]$f[3])
      $ec = $fac.AccessConstraints.AddConstraint(14)
      $ec.EnableMin = $true; $ec.Min = 5.0; $ec.EnableMax = $true; $ec.Max = 90.0
      Log ('FAC-OK ' + $f[0])
    } catch { Log ('FAC-FAIL ' + $f[0] + ': ' + $_.Exception.Message) }
  }

  $ev = New-Object System.Collections.ArrayList
  foreach ($pair in @(@('CZ8A_RB_A2','TGT_CARBSAR_2397'), @('OB_B_A2','TGT_ONEWEB_0552_10539'), @('OB_B_A1','TGT_SOYUZ_MS_29_151'))) {
    try {
      $a = $sc.Children.Item($pair[0]).GetAccessToObject($sc.Children.Item($pair[1]))
      $a.ComputeAccess()
      $n = $a.ComputedAccessIntervalTimes.Count
      $w0 = ''; $w1 = ''
      try { $arr = $a.ComputedAccessIntervalTimes.ToArray([int]0, [int]$n); if ($n -gt 0) { $w0 = $arr[0,0]; $w1 = $arr[0,1] } }
      catch { $arr2 = $a.ComputedAccessIntervalTimes; if ($n -gt 0) { $iv = $arr2.GetInterval([int]0); $w0 = $iv[0]; $w1 = $iv[1] } }
      [void]$ev.Add(@{ pair = ($pair -join ' x '); windows = $n; firstStart = $w0; firstEnd = $w1 })
      Log ('ACCESS ' + $pair[0] + ' x ' + $pair[1] + ' count=' + $n + ' first=' + $w0 + ' -> ' + $w1)
    } catch { Log ('ACCESS-FAIL ' + $pair[0] + ': ' + $_.Exception.Message) }
  }

  $scPath = $SAVEDIR + '\scenario-1-space.sc'
  try { $root.SaveScenarioAs($scPath); Log 'SAVE1-OK' } catch { Log ('SAVE1-FAIL: ' + $_.Exception.Message) }

  try {
    $root.CloseScenario()
    Start-Sleep -Seconds 2
    $root.LoadScenario($scPath)
    Start-Sleep -Seconds 3
    $sc2 = $root.CurrentScenario
    Log ('RELOAD1-OK children=' + $sc2.Children.Count)
    $a = $sc2.Children.Item('CZ8A_RB_A2').GetAccessToObject($sc2.Children.Item('TGT_CARBSAR_2397'))
    $a.ComputeAccess()
    Log ('RELOAD1-ACCESS count=' + $a.ComputedAccessIntervalTimes.Count)
  } catch { Log ('RELOAD1-FAIL: ' + $_.Exception.Message) }

  $ev | ConvertTo-Json | Set-Content -Encoding UTF8 ($DELIV + '\stk-access-smoke-sc1.json')
  Log 'EV-SAVED'
  $app.Quit()
} catch {
  Log ('FAIL: ' + $_.Exception.Message)
  try { $app.Quit() } catch {}
}
