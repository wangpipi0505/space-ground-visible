# STK03 FINAL: build scenario-2-ground.sc
# 9 red-sat variants (J2Perturbation classical J2000) + CARBSAR_COPY (SGP4 field segments)
# + G_URUMQI + 4 stations + 2 missiles (.e external) + sample accesses + save/reload roundtrip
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
  $root.ExecuteCommand('New / Scenario Scenario2') | Out-Null
  Start-Sleep -Seconds 2
  $sc = $root.CurrentScenario
  $sc.SetTimePeriod('22 Dec 2026 00:00:00.000', '22 Dec 2026 02:00:00.000')
  Log 'PERIOD-SET'
  $tlev = Get-Content -Raw ($DELIV + '\tle\values.json') | ConvertFrom-Json

  function Set-Constraints($sat, $kind) {
    $ac = $sat.AccessConstraints
    if ($kind -eq 'BSPACE') {
      # P-SPACE: Range 500-12000 km, Elev -60..60, rate Max 0.3, Sun 30
      $rc = $ac.AddConstraint(34); $rc.EnableMin = $true; $rc.Min = 500.0; $rc.EnableMax = $true; $rc.Max = 12000.0
      $ec = $ac.AddConstraint(14); $ec.EnableMin = $true; $ec.Min = -60.0; $ec.EnableMax = $true; $ec.Max = 60.0
      $wc = $ac.AddConstraint(3); $wc.EnableMin = $false; $wc.EnableMax = $true; $wc.Max = 0.3
      $scx = $ac.AddConstraint(29); $scx.Angle = 30.0
    } elseif ($kind -eq 'BGROUND') {
      # P-GROUND: Range max 2500, Elev -85..-10, rate Max 0.5, Sun 20
      $rc = $ac.AddConstraint(34); $rc.EnableMin = $false; $rc.EnableMax = $true; $rc.Max = 2500.0
      $ec = $ac.AddConstraint(14); $ec.EnableMin = $true; $ec.Min = -85.0; $ec.EnableMax = $true; $ec.Max = -10.0
      $wc = $ac.AddConstraint(3); $wc.EnableMin = $false; $wc.EnableMax = $true; $wc.Max = 0.5
      $scx = $ac.AddConstraint(29); $scx.Angle = 20.0
    } elseif ($kind -eq 'DCONE') {
      # D ring cone [59,79] from nadir <=> elevation [11,31]; Sun 45; range unlimited
      $ec = $ac.AddConstraint(14); $ec.EnableMin = $true; $ec.Min = 11.0; $ec.EnableMax = $true; $ec.Max = 31.0
      $scx = $ac.AddConstraint(29); $scx.Angle = 45.0
    }
  }

  # red satellite variants (J2Perturbation classical, J2000)
  $sats = @(
    @('DSAT',  'DSAT',  7530.612,        0.00085,  64.8,    120.0,     270.0,     30.0,     '22 Dec 2026 00:00:00.000000'),
    @('A0176', 'A0176', 7532.00905282779, 0.0006635, 64.79,  292.3853,  309.0903,  50.9536,  '21 Dec 2026 22:54:58.137984'),
    @('A0174', 'A0174', 7532.019219401116, 0.0006552, 64.7916, 292.6116, 308.9438, 51.1007, '21 Dec 2026 21:24:19.670976')
  )
  foreach ($s in $sats) {
    foreach ($kind in 'BSPACE','BGROUND','DCONE') {
      $nm = $s[0] + '_' + $kind
      try {
        $sat = $sc.Children.New(18, $nm)
        $prop = $sat.Propagator   # default J2Perturbation
        $rep = $prop.InitialState.Representation
        $rep.Epoch = $s[8]
        $cls = $rep.ConvertTo(1)   # eOrbitStateClassical
        $cls.CoordinateSystemType = 3   # eCoordinateSystemJ2000
        $cls.SizeShapeType = 4          # eSizeShapeSemimajorAxis
        $cls.SizeShape.SemiMajorAxis = [double]$s[2]
        $cls.SizeShape.Eccentricity = [double]$s[3]
        $cls.Orientation.Inclination = [double]$s[4]
        $cls.Orientation.ArgOfPerigee = [double]$s[6]
        $cls.Orientation.AscNodeType = 1  # eAscNodeRAAN
        $cls.Orientation.AscNode.Value = [double]$s[5]
        $cls.LocationType = 2             # eLocationMeanAnomaly
        $cls.Location.Value = [double]$s[7]
        $rep.Assign($cls)
        $prop.UseScenarioAnalysisTime = $true
        $prop.Step = 60.0
        $prop.Propagate()
        Set-Constraints $sat $kind
        Log ('SAT-OK ' + $nm)
      } catch { Log ('SAT-FAIL ' + $nm + ': ' + $_.Exception.Message) }
    }
  }

  # CARBSAR copy (SGP4 field segments)
  try {
    $sat = $sc.Children.New(18, 'CARBSAR_COPY')
    $sat.SetPropagatorType(4)
    $prop = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($sat.Propagator), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorSGP4'))
    $seg = $prop.Segments.AddSeg()
    $v = $tlev.'TGT_CARBSAR_2397'
    $seg.SSCNum = $v.ssc; $seg.RevNumber = 1
    $seg.Epoch = [double]$v.epoch
    $seg.Inclination = [double]$v.incDeg; $seg.RAAN = [double]$v.raanDeg
    $seg.Eccentricity = [double]$v.ecc; $seg.ArgOfPerigee = [double]$v.argpDeg
    $seg.MeanAnomaly = [double]$v.maDeg
    $seg.MeanMotion = [double]$v.mmRevDay * 0.0041666667
    $seg.MeanMotionDot = 0.0; $seg.BStar = [double]$v.bstar
    $prop.UseScenarioAnalysisTime = $true; $prop.Step = 60.0
    $prop.Propagate()
    Log 'CARBSAR-OK'
  } catch { Log ('CARBSAR-FAIL: ' + $_.Exception.Message) }

  # facilities
  $facs = @(
    @('G_URUMQI', 43.83, 87.58, 0.8, $false),
    @('ST_KASHI', 39.47, 75.99, 1.29, $true),
    @('ST_TAIYUAN', 37.87, 112.55, 0.8, $true),
    @('ST_XIAN', 34.26, 108.94, 0.4, $true),
    @('ST_SANYA', 18.25, 109.51, 0.007, $true)
  )
  foreach ($f in $facs) {
    try {
      $fac = $sc.Children.New(8, $f[0])
      $fac.Position.AssignGeodetic([double]$f[1], [double]$f[2], [double]$f[3])
      if ($f[4]) {
        $ec = $fac.AccessConstraints.AddConstraint(14)
        $ec.EnableMin = $true; $ec.Min = 5.0; $ec.EnableMax = $true; $ec.Max = 90.0
      }
      Log ('FAC-OK ' + $f[0])
    } catch { Log ('FAC-FAIL ' + $f[0] + ': ' + $_.Exception.Message) }
  }

  # missiles with external .e
  foreach ($mn in 'MISSILE_URUMQI','MISSILE_HONOLULU') {
    try {
      $mfile = $DELIV + '\' + $mn.ToLower().Replace('missile_', 'missile-') + '.e'
      $mis = $sc.Children.New(13, $mn)
      $mis.SetTrajectoryType(6)   # ePropagatorStkExternal
      $mt = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
      $mt.Filename = $mfile
      Log ('FILENAME-READBACK ' + $mn + ': ' + $mt.Filename)
      $mt.Propagate()
      Log ('MIS-OK ' + $mn)
    } catch { Log ('MIS-FAIL ' + $mn + ': ' + $_.Exception.Message) }
  }

  # sample accesses
  $ev = New-Object System.Collections.ArrayList
  foreach ($pair in @(
      @('DSAT_DCONE','MISSILE_URUMQI'), @('A0176_DCONE','MISSILE_HONOLULU'),
      @('DSAT_BSPACE','CARBSAR_COPY'), @('A0176_BGROUND','G_URUMQI'))) {
    try {
      $a = $sc.Children.Item($pair[0]).GetAccessToObject($sc.Children.Item($pair[1]))
      $a.ComputeAccess()
      $n = $a.ComputedAccessIntervalTimes.Count
      $w0=''; $w1=''
      if ($n -gt 0) {
        try { $arr = $a.ComputedAccessIntervalTimes.ToArray([int]0, [int]$n); $w0 = $arr[0,0]; $w1 = $arr[0,1] }
        catch { $iv = $a.ComputedAccessIntervalTimes.GetInterval([int]0); $w0 = $iv[0]; $w1 = $iv[1] }
      }
      [void]$ev.Add(@{ pair = ($pair -join ' x '); windows = $n; firstStart = $w0; firstEnd = $w1 })
      Log ('ACCESS ' + $pair[0] + ' x ' + $pair[1] + ' count=' + $n + ' first=' + $w0 + ' -> ' + $w1)
    } catch { Log ('ACCESS-FAIL ' + $pair[0] + ': ' + $_.Exception.Message) }
  }

  # missile position sanity via DP
  try {
    $mis = $sc.Children.Item('MISSILE_URUMQI')
    $dp = $mis.DataProviders.Item('Cartesian Position')
    $r = $dp.Group.Item(10).ExecSingle('22 Dec 2026 00:00:00.000')
    $row = $r.DataSets.GetRow(0)
    $x=[double]$row[1]; $y=[double]$row[2]; $z=[double]$row[3]
    $rad=[Math]::Sqrt($x*$x+$y*$y+$z*$z)
    Log ('MIS-POS-T0 J2000 |r|km=' + [Math]::Round($rad,3) + ' xyz=' + $row[1] + ',' + $row[2] + ',' + $row[3])
    $r2 = $dp.Group.Item(10).ExecSingle('22 Dec 2026 00:05:00.000')
    $row2 = $r2.DataSets.GetRow(0)
    $x2=[double]$row2[1]; $y2=[double]$row2[2]; $z2=[double]$row2[3]
    Log ('MIS-POS-T300 |r|km=' + [Math]::Round([Math]::Sqrt($x2*$x2+$y2*$y2+$z2*$z2),3))
  } catch { Log ('MIS-DP-FAIL: ' + $_.Exception.Message) }

  # save + reload
  $scPath = $SAVEDIR + '\scenario-2-ground.sc'
  try { $root.SaveScenarioAs($scPath); Log 'SAVE2-OK' } catch { Log ('SAVE2-FAIL: ' + $_.Exception.Message) }
  try {
    $root.CloseScenario()
    Start-Sleep -Seconds 2
    $root.LoadScenario($scPath)
    Start-Sleep -Seconds 3
    $sc2 = $root.CurrentScenario
    Log ('RELOAD2-OK children=' + $sc2.Children.Count)
    $a = $sc2.Children.Item('DSAT_BSPACE').GetAccessToObject($sc2.Children.Item('CARBSAR_COPY'))
    $a.ComputeAccess()
    Log ('RELOAD2-ACCESS DSAT_BSPACE x CARBSAR count=' + $a.ComputedAccessIntervalTimes.Count)
  } catch { Log ('RELOAD2-FAIL: ' + $_.Exception.Message) }

  $ev | ConvertTo-Json | Set-Content -Encoding UTF8 ($DELIV + '\stk-access-smoke-sc2.json')
  Log 'EV-SAVED'
  $app.Quit()
} catch {
  Log ('FAIL: ' + $_.Exception.Message)
  try { $app.Quit() } catch {}
}
