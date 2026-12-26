# STK09 (2026-12-27): BMISSILE 6 pairs re-run with REAL ballistic ephemerides using the
# proven STK07 v9 method (STK07-offset-compare.md section 2, 9-iteration evidence chain).
# Background: STK03 saved the scenario missile objects as Rocket propagators (iron proof
# results/stk/build/MISSILE_URUMQI.mi) so STK03/04/05 BMISSILE pairs never carried the
# ballistic .e on the STK side (STK04 exports all 0 windows were "no data", not geometry).
# v9 method: stk.v.5.0 header + DistanceUnit Kilometers ephemerides (data rows unchanged),
# carried on SATELLITE objects via ePropagatorStkExternal, mandatory DP-first-row unit
# check (x=-4355.672929 km must match .e row 1; the v8 metre trap is excluded by this).
# offset-0 for BOTH missiles this round (no T+500 shift): MIS_URUMQI_EPH0 (0..900 s) and
# MIS_HONOLULU_EPH0 (0..1800 s).
# Sanities: (a) A0176_DCONE x MIS_HONOLULU_EPH0 must stay 0 windows (v9 baseline);
# (b) DSAT_BSPACE x CARBSAR_COPY must equal 5 windows (STK04 baseline) as a positive
# control proving the observers are loaded and constrained exactly as in STK04.
# Scenario is NEVER saved. Launch discipline: Visible=$true, wait 8s, object model only.
# NOTE: Log() writes to file ONLY (Write-Output would pollute function return values).
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk09-run-bmissile.log'
$EPH_UR = $DELIV + '\missile-urumqi-clean50.e'
$EPH_HO = $DELIV + '\missile-honolulu-clean50.e'
$ExpectedChildren = 17
$CSTR_BSPACE = 'Range Min 500 / Max 12000 km; ElevationAngle Min -60 / Max 60 deg; AngularRate Max 0.3 deg/s (EnableMin=false); LOSSunExclusion 30 deg'
$CSTR_DCONE = 'ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
function Parse-StkEpoch($s) {
  try { return [datetime]::ParseExact($s, 'dd MMM yyyy HH:mm:ss.fff', [System.Globalization.CultureInfo]::InvariantCulture) }
  catch { return $null }
}
function Try-Pos($obj, $objName, $epoch) {
  try {
    $dp = $obj.DataProviders.Item('Cartesian Position')
    $r = $dp.Group.Item([int]10).ExecSingle($epoch)
    $rc = -1
    try { $rc = $r.DataSets.Count } catch { }
    if ($rc -gt 0) {
      $row = $r.DataSets.GetRow(0)
      Log ('POS-OK ' + $objName + ' ' + $epoch + ' J2000 x=' + $row[1] + ' y=' + $row[2] + ' z=' + $row[3])
      return ,@([double]$row[1],[double]$row[2],[double]$row[3])
    }
    Log ('POS-EMPTY ' + $objName + ' ' + $epoch + ' DataSets=' + $rc)
    return $null
  } catch { Log ('POS-ERR ' + $objName + ' ' + $epoch + ' : ' + $_.Exception.Message); return $null }
}
function New-EphSat($sc, $name, $efile, $epochCheck) {
  # v9 method: satellite object carries the ballistic .e via ePropagatorStkExternal (SetPropagatorType 6)
  $sat = $sc.Children.New(18, $name)
  $sat.SetPropagatorType(6)
  $p = $sat.Propagator
  $p.Filename = $efile
  Log ('EPH ' + $name + ' filename=' + $p.Filename)
  $p.Propagate()
  $pos = Try-Pos $sat $name $epochCheck
  return @{ sat = $sat; pos = $pos }
}
function Get-CstrReadback($obj) {
  $ac = $obj.AccessConstraints
  $parts = @()
  $n = -1
  try { $n = $ac.Count } catch { }
  if ($n -lt 0) { $n = 0; while ($n -lt 20) { try { [void]$ac.Item([int]$n); $n++ } catch { break } } }
  for ($i = 0; $i -lt $n; $i++) {
    try {
      $c = $ac.Item([int]$i)
      $nm = ''
      try { $nm = $c.Name } catch { $nm = '?' }
      $d = @()
      foreach ($p in 'EnableMin','Min','EnableMax','Max','Angle') { try { $d += ($p + '=' + $c.$p) } catch { } }
      $parts += ('item' + $i + '(' + $nm + '): ' + ($d -join ' '))
    } catch { $parts += ('item' + $i + ': ERR ' + $_.Exception.Message) }
  }
  if ($parts.Count -eq 0) { return 'UNREADABLE' }
  return ($parts -join '; ')
}
function Compute-Access($obs, $obsName, $tgt, $tgtName) {
  try {
    $a = $obs.GetAccessToObject($tgt)
    $a.ComputeAccess()
    $n = $a.ComputedAccessIntervalTimes.Count
    $ivs = @()
    if ($n -gt 0) {
      $arr = $a.ComputedAccessIntervalTimes.ToArray([int]0, [int]$n)
      for ($i = 0; $i -lt $n; $i++) { $ivs += ,@([string]$arr[$i,0], [string]$arr[$i,1]) }
    }
    $total = 0.0; $parseOk = $true
    foreach ($iv in $ivs) {
      $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
      if ($null -eq $s -or $null -eq $e) { $parseOk = $false } else { $total += ($e - $s).TotalSeconds }
    }
    $totalR = $null
    if ($parseOk) { $totalR = [Math]::Round($total, 3) }
    Log ('ACCESS-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' totalSec=' + $totalR)
    foreach ($iv in $ivs) { Log ('ACCESS-IV ' + $obsName + ' x ' + $tgtName + '  ' + $iv[0] + ' -> ' + $iv[1]) }
    return @{ windows = $n; ivs = $ivs; totalSec = $totalR }
  } catch { Log ('ACCESS-ERR ' + $obsName + ' x ' + $tgtName + ' : ' + $_.Exception.Message); return @{ windows = -1; ivs = @(); totalSec = $null } }
}
function Export-Pair($grp, $obsName, $tgtName, $carrier, $ephNote, $acc, $computeMs, $fname, $cstrText) {
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK09 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : STK09 real-ephemeris re-run, v9 method (stk.v.5.0 + DistanceUnit Kilometers, data rows unchanged from STK03 .e; DP first-row unit check x=-4355.672929 km passed; supersedes STK04 BMISSILE exports whose missile targets were Rocket propagators with no ephemeris data, see STK07-offset-compare.md section 2)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Group        : ' + $grp)
  [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
  [void]$sb.AppendLine('CarrierObject: ' + $carrier + ' (satellite object carrying the ballistic .e J2000 rows; geometrically identical target for Access)')
  [void]$sb.AppendLine('TargetEphem  : ' + $ephNote)
  [void]$sb.AppendLine('Constraints  : ' + $cstrText)
  [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
  [void]$sb.AppendLine('ComputeMs    : ' + $computeMs)
  [void]$sb.AppendLine('Windows      : ' + $acc.windows)
  if ($null -ne $acc.totalSec) { [void]$sb.AppendLine('TotalSec     : ' + $acc.totalSec) } else { [void]$sb.AppendLine('TotalSec     : n/a (epoch parse failed, raw intervals below are authoritative)') }
  $idx = 1
  foreach ($iv in $acc.ivs) {
    $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
    $dur = ''
    if ($null -ne $s -and $null -ne $e) { $dur = [Math]::Round(($e - $s).TotalSeconds, 3).ToString() + 's' }
    [void]$sb.AppendLine('  ' + $idx.ToString('000') + '  ' + $iv[0] + ' -> ' + $iv[1] + '  ' + $dur)
    $idx++
  }
  Set-Content -Path ($DELIV + '\' + $fname) -Value $sb.ToString() -Encoding ASCII
  Log ('EXPORT ' + $fname)
}
# geometry probe at one epoch (tSec seconds after 22 Dec 2026 00:00, clamped to [0,endSec]):
# range / radial elevation / Earth-block / LOS rate (deg/s, central diff on clamped +-1s).
# Written in the v9-proven style: pure scalar locals, no helper-array arithmetic
# (the first draft used an array-returning helper and hit PS array-operator semantics).
function Geom-Sample($dpObs, $dpTgt, $tSec, $endSec) {
  $s1 = $tSec - 1; if ($s1 -lt 0) { $s1 = 0 }
  $s2 = $tSec + 1; if ($s2 -gt $endSec) { $s2 = $endSec }
  $base = [datetime] '2026-12-22 00:00:00'
  $tStr = $base.AddSeconds($tSec).ToString('HH:mm:ss')
  $tStr1 = $base.AddSeconds($s1).ToString('HH:mm:ss')
  $tStr2 = $base.AddSeconds($s2).ToString('HH:mm:ss')
  try {
    $rRes  = $dpObs.ExecSingle('22 Dec 2026 ' + $tStr);  $tRes  = $dpTgt.ExecSingle('22 Dec 2026 ' + $tStr)
    if ($rRes.DataSets.Count -eq 0 -or $tRes.DataSets.Count -eq 0) { return $null }
    $rRes1 = $dpObs.ExecSingle('22 Dec 2026 ' + $tStr1); $tRes1 = $dpTgt.ExecSingle('22 Dec 2026 ' + $tStr1)
    $rRes2 = $dpObs.ExecSingle('22 Dec 2026 ' + $tStr2); $tRes2 = $dpTgt.ExecSingle('22 Dec 2026 ' + $tStr2)
    if ($rRes1.DataSets.Count -eq 0 -or $tRes1.DataSets.Count -eq 0 -or $rRes2.DataSets.Count -eq 0 -or $tRes2.DataSets.Count -eq 0) { return $null }
    $rr  = $rRes.DataSets.GetRow(0);  $tr  = $tRes.DataSets.GetRow(0)
    $rr1 = $rRes1.DataSets.GetRow(0); $tr1 = $tRes1.DataSets.GetRow(0)
    $rr2 = $rRes2.DataSets.GetRow(0); $tr2 = $tRes2.DataSets.GetRow(0)
    $ox=[double]$rr[1];  $oy=[double]$rr[2];  $oz=[double]$rr[3]
    $tx=[double]$tr[1];  $ty=[double]$tr[2];  $tz=[double]$tr[3]
    $ox1=[double]$rr1[1]; $oy1=[double]$rr1[2]; $oz1=[double]$rr1[3]
    $tx1=[double]$tr1[1]; $ty1=[double]$tr1[2]; $tz1=[double]$tr1[3]
    $ox2=[double]$rr2[1]; $oy2=[double]$rr2[2]; $oz2=[double]$rr2[3]
    $tx2=[double]$tr2[1]; $ty2=[double]$tr2[2]; $tz2=[double]$tr2[3]
    $losx=$tx-$ox; $losy=$ty-$oy; $losz=$tz-$oz
    $range=[Math]::Sqrt($losx*$losx+$losy*$losy+$losz*$losz)
    $onorm=[Math]::Sqrt($ox*$ox+$oy*$oy+$oz*$oz)
    $cosUp=($ox*$losx+$oy*$losy+$oz*$losz)/($onorm*$range)
    $elev=90.0-[Math]::Acos([Math]::Min(1.0,[Math]::Max(-1.0,$cosUp)))*180.0/[Math]::PI
    # Earth block: min distance of LOS SEGMENT to Earth centre vs R=6378.137.
    # closest-approach parameter along the LOS from the observer is t* = -(o.u) (u = unit LOS);
    # clamp to [0,range] -> endpoint distance; inside -> perpendicular distance |cp|.
    $ux=$losx/$range; $uy=$losy/$range; $uz=$losz/$range
    $proj=$ox*$ux+$oy*$uy+$oz*$uz
    $tst=-$proj
    $cx=$ox+$tst*$ux; $cy=$oy+$tst*$uy; $cz=$oz+$tst*$uz
    $cpn=[Math]::Sqrt($cx*$cx+$cy*$cy+$cz*$cz)
    if     ($tst -ge 0 -and $tst -le $range) { $minD=$cpn }
    elseif ($tst -lt 0)                      { $minD=$onorm }
    else                                     { $minD=$range }
    $blocked=($minD -lt 6378.137)
    # LOS angular rate: angle between unit LOS at s1 and s2 divided by (s2-s1) seconds
    $l1x=$tx1-$ox1; $l1y=$ty1-$oy1; $l1z=$tz1-$oz1
    $l2x=$tx2-$ox2; $l2y=$ty2-$oy2; $l2z=$tz2-$oz2
    $n1=[Math]::Sqrt($l1x*$l1x+$l1y*$l1y+$l1z*$l1z)
    $n2=[Math]::Sqrt($l2x*$l2x+$l2y*$l2y+$l2z*$l2z)
    $cd=($l1x*$l2x+$l1y*$l2y+$l1z*$l2z)/($n1*$n2)
    $rate=[Math]::Acos([Math]::Min(1.0,[Math]::Max(-1.0,$cd)))*180.0/[Math]::PI/([double]($s2-$s1))
    $talt=[Math]::Sqrt($tx*$tx+$ty*$ty+$tz*$tz)-6378.137
    return @{ time=$tStr; rangeKm=[Math]::Round($range,3); radialElevDeg=[Math]::Round($elev,4); earthBlocked=$blocked; losRateDegPerSec=[Math]::Round($rate,4); tgtAltKm=[Math]::Round($talt,3) }
  } catch { Log ('GEOM-ERR ' + $tStr + ' line=' + $_.InvocationInfo.ScriptLineNumber + ' : ' + $_.Exception.Message); return $null }
}
# ---------------------------------------------------------------- main
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
if ($before.Count -gt 0) { Log 'WARN: pre-existing STK processes - not owned by this session, will not be killed' }
$app = $null; $exitCode = 0
try {
  if (-not (Test-Path $EPH_UR)) { Log 'ABORT: missile-urumqi-clean50.e missing'; exit 6 }
  if (-not (Test-Path $EPH_HO)) { Log 'ABORT: missile-honolulu-clean50.e missing'; exit 6 }
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Start-Sleep -Seconds 8
  $root = $app.Personality2
  Log 'LAUNCH-OK'
  try { $root.CloseScenario(); Start-Sleep -Seconds 1; Log 'CLOSE-EXISTING-SCENARIO-OK' } catch { Log 'NO-EXISTING-SCENARIO' }
  $swLoad = [System.Diagnostics.Stopwatch]::StartNew()
  $root.LoadScenario($SCPATH)
  Start-Sleep -Seconds 3
  $sc = $root.CurrentScenario
  $swLoad.Stop()
  Log ('LOADED children=' + $sc.Children.Count + ' name=' + $sc.InstanceName + ' loadMs=' + $swLoad.ElapsedMilliseconds)
  if ($sc.Children.Count -ne $ExpectedChildren) {
    Log ('ABORT: children count ' + $sc.Children.Count + ' != ' + $ExpectedChildren)
    $app.Quit(); exit 3
  }
  # --- constraint readbacks (evidence: loaded scenario carries STK03 BSPACE constraints) ---
  $rb = New-Object System.Collections.ArrayList
  foreach ($nm in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE','A0176_DCONE','CARBSAR_COPY')) {
    try { $r = Get-CstrReadback ($sc.Children.Item($nm)) }
    catch { $r = 'READBACK-THREW: ' + $_.Exception.Message }
    Log ('CSTR-READBACK ' + $nm + ' : ' + $r)
    [void]$rb.Add(@{ object = $nm; constraints = $r })
  }
  # --- v9 ephemeris carriers with mandatory DP unit checks ---
  $sUr = New-EphSat $sc 'MIS_URUMQI_EPH0' $EPH_UR '22 Dec 2026 00:00:00.000'
  if ($null -eq $sUr.pos) { Log 'ABORT: urumqi ephemeris has no data'; $app.Quit(); exit 4 }
  if ([Math]::Abs($sUr.pos[0] - (-4355.672929)) -gt 0.001) {
    Log ('ABORT: urumqi DP first row x=' + $sUr.pos[0] + ' != .e row 1 -4355.672929 km (unit mismatch)')
    $app.Quit(); exit 4
  }
  Log 'UNIT-CHECK-OK urumqi x=-4355.672929 km matches .e row 1'
  $sHo = New-EphSat $sc 'MIS_HONOLULU_EPH0' $EPH_HO '22 Dec 2026 00:00:00.000'
  if ($null -eq $sHo.pos) { Log 'ABORT: honolulu ephemeris has no data'; $app.Quit(); exit 4 }
  if ([Math]::Abs($sHo.pos[0] - (-4355.672929)) -gt 0.001) {
    Log ('ABORT: honolulu DP first row x=' + $sHo.pos[0] + ' != .e row 1 -4355.672929 km (unit mismatch)')
    $app.Quit(); exit 4
  }
  Log 'UNIT-CHECK-OK honolulu x=-4355.672929 km matches .e row 1'
  # --- sanity (a): DCONE offset-0 baseline must stay 0 (v9) ---
  $san0 = Compute-Access ($sc.Children.Item('A0176_DCONE')) 'A0176_DCONE' $sHo.sat 'MIS_HONOLULU_EPH0(offset0)'
  if ($san0.windows -ne 0) { Log ('ABORT: offset-0 sanity expected 0 got ' + $san0.windows); $app.Quit(); exit 7 }
  Log 'SANITY-MATCH A0176_DCONE x MIS_HONOLULU_EPH0 windows=0 (v9 baseline reproduced)'
  # --- sanity (b): positive control DSAT_BSPACE x CARBSAR_COPY must be 5 (STK04 baseline) ---
  $swSan = [System.Diagnostics.Stopwatch]::StartNew()
  $san1 = Compute-Access ($sc.Children.Item('DSAT_BSPACE')) 'DSAT_BSPACE' ($sc.Children.Item('CARBSAR_COPY')) 'CARBSAR_COPY'
  $swSan.Stop()
  if ($san1.windows -ne 5) {
    Log ('FALLBACK: positive control expected 5 got ' + $san1.windows + ' - re-propagating vehicles')
    foreach ($nm in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE','CARBSAR_COPY')) {
      try { $sc.Children.Item($nm).Propagator.Propagate(); Log ('REPROP-OK ' + $nm) }
      catch { Log ('REPROP-FAIL ' + $nm + ' : ' + $_.Exception.Message) }
    }
    try { $sUr.sat.Propagator.Propagate(); $sHo.sat.Propagator.Propagate(); Log 'REPROP-OK carriers' } catch { Log ('REPROP-FAIL carriers : ' + $_.Exception.Message) }
    $san0 = Compute-Access ($sc.Children.Item('A0176_DCONE')) 'A0176_DCONE' $sHo.sat 'MIS_HONOLULU_EPH0(offset0)'
    $san1 = Compute-Access ($sc.Children.Item('DSAT_BSPACE')) 'DSAT_BSPACE' ($sc.Children.Item('CARBSAR_COPY')) 'CARBSAR_COPY'
    if ($san0.windows -ne 0 -or $san1.windows -ne 5) {
      Log ('ABORT: sanity after reprop offset0=' + $san0.windows + ' positive=' + $san1.windows)
      $app.Quit(); exit 8
    }
  }
  Log 'SANITY-MATCH DSAT_BSPACE x CARBSAR_COPY windows=5 (STK04 baseline reproduced)'
  Export-Pair 'SANITY_BBLUE' 'DSAT_BSPACE' 'CARBSAR_COPY' 'CARBSAR_COPY(scene object)' 'scene SGP4 segments (unchanged)' $san1 $swSan.ElapsedMilliseconds 'STK09_SANITY_BBLUE_DSAT_BSPACE__CARBSAR_COPY.txt' $CSTR_BSPACE
  # --- main: 6 BMISSILE pairs on real ephemerides ---
  $pairs = @()
  $spec = @(
    @('DSAT_BSPACE','MISSILE_URUMQI','MIS_URUMQI_EPH0',$sUr.sat,'missile-urumqi-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:15:00 UTC, 9001 rows)'),
    @('A0176_BSPACE','MISSILE_URUMQI','MIS_URUMQI_EPH0',$sUr.sat,'missile-urumqi-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:15:00 UTC, 9001 rows)'),
    @('A0174_BSPACE','MISSILE_URUMQI','MIS_URUMQI_EPH0',$sUr.sat,'missile-urumqi-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:15:00 UTC, 9001 rows)'),
    @('DSAT_BSPACE','MISSILE_HONOLULU','MIS_HONOLULU_EPH0',$sHo.sat,'missile-honolulu-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:30:00 UTC, 18001 rows)'),
    @('A0176_BSPACE','MISSILE_HONOLULU','MIS_HONOLULU_EPH0',$sHo.sat,'missile-honolulu-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:30:00 UTC, 18001 rows)'),
    @('A0174_BSPACE','MISSILE_HONOLULU','MIS_HONOLULU_EPH0',$sHo.sat,'missile-honolulu-clean50.e (offset-0, ScenarioEpoch 22 Dec 2026 00:00:00, coverage 00:00:00~00:30:00 UTC, 18001 rows)')
  )
  foreach ($sp in $spec) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $acc = Compute-Access ($sc.Children.Item($sp[0])) $sp[0] $sp[3] $sp[2]
    $sw.Stop()
    $fname = 'STK09_BMISSILE_' + $sp[0] + '__' + $sp[1] + '.txt'
    Export-Pair 'BMISSILE' $sp[0] $sp[1] $sp[2] $sp[4] $acc $sw.ElapsedMilliseconds $fname $CSTR_BSPACE
    $pairs += ,@($sp[0], $sp[1], $sp[2], $acc.windows, $acc.totalSec, $sw.ElapsedMilliseconds, $fname, $acc.ivs)
  }
  # --- geometry probe (attribution aid, runs for every pair over the missile coverage) ---
  $probe = New-Object System.Collections.ArrayList
  foreach ($sp in $spec) {
    $obsName = $sp[0]; $carrier = $sp[2]
    $endSec = 900; if ($carrier -eq 'MIS_HONOLULU_EPH0') { $endSec = 1800 }
    $dpObs = ($sc.Children.Item($obsName)).DataProviders.Item('Cartesian Position').Group.Item([int]10)
    $dpTgt = $sp[3].DataProviders.Item('Cartesian Position').Group.Item([int]10)
    $open = 0; $closed = 0; $samples = New-Object System.Collections.ArrayList
    for ($t = 0; $t -le $endSec; $t += 60) {
      $g = Geom-Sample $dpObs $dpTgt $t $endSec
      if ($null -eq $g) { continue }
      if ($g.earthBlocked) { $closed++ } else { $open++ }
      [void]$samples.Add($g)
    }
    Log ('GEOM ' + $obsName + ' x ' + $carrier + ' samples=' + $samples.Count + ' losOpen=' + $open + ' earthBlocked=' + $closed)
    [void]$probe.Add(@{ observer=$obsName; carrier=$carrier; missileCoverageSec=@(0,$endSec); samples=$samples.ToArray(); losOpenCount=$open; earthBlockedCount=$closed })
  }
  # window-endpoint fine sampling if any pair produced windows
  $winSamples = New-Object System.Collections.ArrayList
  foreach ($p in $pairs) {
    if ($p[3] -gt 0) {
      $obsName = $p[0]; $carrier = $p[2]
      $dpObs = ($sc.Children.Item($obsName)).DataProviders.Item('Cartesian Position').Group.Item([int]10)
      $dpTgt = $null
      if ($carrier -eq 'MIS_URUMQI_EPH0') { $dpTgt = $sUr.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) } else { $dpTgt = $sHo.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) }
      $idx = 0
      $endSec = 900; if ($carrier -eq 'MIS_HONOLULU_EPH0') { $endSec = 1800 }
      foreach ($iv in $p[7]) {
        $idx++
        $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
        $base = [datetime] '2026-12-22 00:00:00'
        $pts = @(($s-$base).TotalSeconds, ($s-$base).TotalSeconds+1, (($s-$base).TotalSeconds+($e-$base).TotalSeconds)/2.0, ($e-$base).TotalSeconds-1, ($e-$base).TotalSeconds)
        foreach ($pt in $pts) {
          $g = Geom-Sample $dpObs $dpTgt ([int][Math]::Round($pt)) $endSec
          if ($null -ne $g) { $g.pair = ($obsName + ' x ' + $carrier + ' window ' + $idx); [void]$winSamples.Add($g) }
        }
        Log ('GEOM-WIN ' + $obsName + ' x ' + $carrier + ' window ' + $idx + ' ' + $iv[0] + ' -> ' + $iv[1] + ' sampled')
      }
    }
  }
  # --- summary artifacts (scenario NEVER saved) ---
  $pairRows = New-Object System.Collections.ArrayList
  foreach ($p in $pairs) {
    [void]$pairRows.Add(@{ observer=$p[0]; target=$p[1]; carrier=$p[2]; windows=$p[3]; totalSec=$p[4]; computeMs=$p[5]; file=$p[6]; intervals=$p[7] })
  }
  ConvertTo-Json -InputObject @{
    runVersion = 'STK09 v9-method real-ephemeris re-run (stk.v.5.0 + DistanceUnit Kilometers; satellite StkExternal carriers; DP unit check x=-4355.672929 km passed for MIS_URUMQI_EPH0 and MIS_HONOLULU_EPH0; STK04 BMISSILE exports were Rocket-propagator no-data, superseded by this run)'
    offsetMode = 'offset-0 for both missiles (launch 2026-12-22T00:00:00Z, no T+500 shift)'
    loadedFrom = 'stk-save/scenario-2-ground.sc'
    scenarioSaved = $false
    constraintsReadback = $rb.ToArray()
    sanity = @{ dconeOffset0Windows = $san0.windows; dconeOffset0Expected = 0; bbluePositiveControlWindows = $san1.windows; bbluePositiveControlExpected = 5; bbluePositiveControlIvs = $san1.ivs }
    pairsTotal = $pairRows.Count
    windowsTotal = (@($pairs | ForEach-Object { $_[3] }) | Measure-Object -Sum).Sum
    pairs = $pairRows.ToArray()
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-bmissile-summary.json')
  ConvertTo-Json -InputObject @{
    purpose = 'STK09 attribution aid: J2000 DP sampling of observer-carrier LOS geometry over each missile coverage (60 s grid); constraints on BSPACE observers are Range 500-12000 km, ElevationAngle -60..60 deg (geodetic), AngularRate <= 0.3 deg/s, LOSSunExclusion 30 deg (sun angle not sampled here); earthBlocked = min distance of the LOS SEGMENT to Earth centre < 6378.137 km (segment closest-approach parameter t* = -(o.u), clamped to the segment)'
    formula = 'radialElevDeg = 90 - arccos(dot(r_obs_hat, LOS_hat)); earthBlocked = min distance of LOS segment to Earth centre < 6378.137 km; losRateDegPerSec = angle(unit LOS(t-1s), unit LOS(t+1s)) / 2'
    probe = $probe.ToArray()
    windowSamples = $winSamples.ToArray()
    computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-geom-probe.json')
  Log ('DONE pairs=' + $pairs.Count + ' windowsTotal=' + ((@($pairs | ForEach-Object { $_[3] }) | Measure-Object -Sum).Sum))
  $app.Quit(); Log 'APP-QUIT-OK'
  $exitCode = 0
} catch {
  Log ('FATAL: ' + $_.Exception.Message)
  $exitCode = 5
  if ($null -ne $app) { try { $app.Quit() } catch { } }
}
Start-Sleep -Seconds 3
$after = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
$newLeft = @($after | Where-Object { $before -notcontains $_ })
foreach ($p in $newLeft) { try { Stop-Process -Id $p -Force; Log ('KILLED-LEFTOVER ' + $p) } catch { } }
$still = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('FINAL-STK-PIDS(mine-left) ' + (@($still | Where-Object { $before -notcontains $_ }) -join ','))
exit $exitCode
