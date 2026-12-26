# STK07 v9 (2026-12-27): final clean-ephemeris offset check.
# Evidence chain: loading METHOD proven with the official training ephemeris (stk07-diag-prop.log);
# STK03 headers (DistanceUnit line + # comments in a stk.v.4.3 file) silently rejected (v6-v8);
# clean stk.v.4.3 without DistanceUnit parses but treats the values as METRES (v8 probe: -4355 km
# appeared as -4.3557 km). Correct fix = stk.v.5.0 header + DistanceUnit Kilometers (official
# stk.v.5.0 sample precedent), data rows unchanged. Targets carried on SATELLITE objects
# (geometrically identical to missile targets for Access). Scenario never saved.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500-v9.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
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
  $sat = $sc.Children.New(18, $name)
  $sat.SetPropagatorType(6)
  $p = $sat.Propagator
  $p.Filename = $efile
  Log ('EPH ' + $name + ' filename=' + $p.Filename)
  $p.Propagate()
  $pos = Try-Pos $sat $name $epochCheck
  return @{ sat = $sat; pos = $pos }
}
function Parse-StkEpoch($s) {
  try { return [datetime]::ParseExact($s, 'dd MMM yyyy HH:mm:ss.fff', [System.Globalization.CultureInfo]::InvariantCulture) }
  catch { return $null }
}
function Access-And-Log($obs, $obsName, $tgt, $tgtName) {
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
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
$app = $null
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Start-Sleep -Seconds 8
  $root = $app.Personality2
  Log 'LAUNCH-OK'
  try { $root.CloseScenario(); Start-Sleep -Seconds 1 } catch { }
  $root.LoadScenario($SCPATH)
  Start-Sleep -Seconds 3
  $sc = $root.CurrentScenario
  Log ('LOADED children=' + $sc.Children.Count)
  # --- targets: stk.v.5.0 + DistanceUnit Kilometers clean ephemerides ---
  $s0 = New-EphSat $sc 'MIS_HONOLULU_EPH0' ($DELIV + '\missile-honolulu-clean50.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $s0.pos) { Log 'ABORT: offset-0 clean50 ephemeris has no data'; $app.Quit(); exit 4 }
  if ([Math]::Abs($s0.pos[0] - (-4355.672929)) -gt 0.001) {
    Log ('ABORT: offset-0 DP first row x=' + $s0.pos[0] + ' != .e first row -4355.672929 km (unit mismatch)')
    $app.Quit(); exit 4
  }
  Log 'UNIT-CHECK-OK offset0 x=-4355.672929 km matches .e row 1'
  $sT = New-EphSat $sc 'MIS_HONOLULU_T500_EPH' ($DELIV + '\missile-honolulu-t500-clean50.e') '22 Dec 2026 00:08:20.000'
  if ($null -eq $sT.pos) { Log 'ABORT: T500 clean50 ephemeris has no data'; $app.Quit(); exit 4 }
  if ([Math]::Abs($sT.pos[0] - (-4355.672929)) -gt 0.001) {
    Log ('ABORT: T500 DP first row x=' + $sT.pos[0] + ' != .e first row -4355.672929 km (unit mismatch)')
    $app.Quit(); exit 4
  }
  Log 'UNIT-CHECK-OK t500 x=-4355.672929 km matches .e row 1'
  # --- accesses ---
  $dcone = $sc.Children.Item('A0176_DCONE')
  $r0 = Access-And-Log $dcone 'A0176_DCONE' $s0.sat 'MIS_HONOLULU_EPH0(offset0)'
  $r1 = Access-And-Log $dcone 'A0176_DCONE' $sT.sat 'MIS_HONOLULU_T500_EPH'
  foreach ($o in @('DSAT_DCONE','A0174_DCONE')) {
    [void](Access-And-Log ($sc.Children.Item($o)) $o $sT.sat 'MIS_HONOLULU_T500_EPH')
  }
  # --- export main pair file ---
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK07 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : v9 (ephemeris = stk.v.5.0 + DistanceUnit Kilometers, data rows unchanged; unit check DP row1 x=-4355.672929 km passed; v1-v8 failed on header rejection or metre default, see stk07-diag-prop.log and stk07-run-t500-v8.log)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Pair         : A0176_DCONE -> MIS_HONOLULU_T500_EPH (satellite object carrying the ballistic .e J2000 ephemeris rows; geometrically identical to a missile target)')
  [void]$sb.AppendLine('TargetEphem  : missile-honolulu-t500-clean50.e (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
  [void]$sb.AppendLine('Constraints  : ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited')
  [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
  [void]$sb.AppendLine('Windows      : ' + $r1.windows)
  if ($null -ne $r1.totalSec) { [void]$sb.AppendLine('TotalSec     : ' + $r1.totalSec) } else { [void]$sb.AppendLine('TotalSec     : n/a') }
  $idx = 1
  foreach ($iv in $r1.ivs) {
    $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
    $dur = ''
    if ($null -ne $s -and $null -ne $e) { $dur = [Math]::Round(($e - $s).TotalSeconds, 3).ToString() + 's' }
    [void]$sb.AppendLine('  ' + $idx.ToString('000') + '  ' + $iv[0] + ' -> ' + $iv[1] + '  ' + $dur)
    $idx++
  }
  Set-Content -Path ($DELIV + '\STK07_DCONE_T500.txt') -Value $sb.ToString() -Encoding ASCII
  Log 'EXPORT STK07_DCONE_T500.txt'
  # --- nadir-angle probe at software window samples ---
  $dpS = $dcone.DataProviders.Item('Cartesian Position').Group.Item([int]10)
  $dpM = $sT.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10)
  $samples = @('00:33:10','00:33:14','00:33:20','00:34:00','00:34:32','00:35:30','00:36:05','00:36:11','00:36:15')
  $rows = New-Object System.Collections.ArrayList
  foreach ($t in $samples) {
    $epoch = '22 Dec 2026 ' + $t + '.000'
    $rs = $dpS.ExecSingle($epoch)
    $rm = $dpM.ExecSingle($epoch)
    if ($rs.DataSets.Count -eq 0 -or $rm.DataSets.Count -eq 0) { Log ('GEOM-SKIP ' + $t); continue }
    $rsr = $rs.DataSets.GetRow(0); $rmr = $rm.DataSets.GetRow(0)
    $sx=[double]$rsr[1]; $sy=[double]$rsr[2]; $sz=[double]$rsr[3]
    $mx=[double]$rmr[1]; $my=[double]$rmr[2]; $mz=[double]$rmr[3]
    $losx=$mx-$sx; $losy=$my-$sy; $losz=$mz-$sz
    $snorm=[Math]::Sqrt($sx*$sx+$sy*$sy+$sz*$sz)
    $lnorm=[Math]::Sqrt($losx*$losx+$losy*$losy+$losz*$losz)
    $cosT = (-$sx*$losx - $sy*$losy - $sz*$losz) / ($snorm*$lnorm)
    $thetaDeg = [Math]::Acos([Math]::Min(1.0,[Math]::Max(-1.0,$cosT)))*180.0/[Math]::PI
    $row = @{ time = $t; rangeKm = [Math]::Round($lnorm,3); nadirAngleDeg = [Math]::Round($thetaDeg,4); elevRadialDeg = [Math]::Round(90.0-$thetaDeg,4) }
    [void]$rows.Add($row)
    Log ('GEOM ' + $t + ' rangeKm=' + $row.rangeKm + ' nadir=' + $row.nadirAngleDeg + ' elevRadial=' + $row.elevRadialDeg)
  }
  ConvertTo-Json -InputObject @{
    runVersion = 'v9 (stk.v.5.0 + DistanceUnit Kilometers ephemerides; DP unit check passed; satellite StkExternal carriers)'
    pair = 'A0176_DCONE x MIS_HONOLULU_T500_EPH'
    band = 'software ring-cone theta [59,79] deg (geocentric radial); STK constraint ElevationAngle [11,31] deg (geodetic horizon)'
    softwareWindow = '2026-12-22 00:33:14 ~ 00:36:11 UTC (177s), software alphaDeg 59.05~59.40 at 5 interior samples (STK07-check-T500-*)'
    formula = 'nadirAngleDeg = arccos(dot(-r_sat_hat, LOS_hat)); elevRadialDeg = 90 - nadirAngleDeg'
    samples = $rows.ToArray()
    offset0Sanity = $r0.windows
    offset0SanityIvs = $r0.ivs
    computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-geom-probe.json')
  ConvertTo-Json -InputObject @{
    runVersion = 'v9'; mainWindows = $r1.windows; mainTotalSec = $r1.totalSec; offset0SanityWindows = $r0.windows
    note = 'STK03 .e headers were silently rejected (stk.v.4.3 + DistanceUnit line + # comments); clean stk.v.4.3 without DistanceUnit parsed values as metres (v8); v9 uses stk.v.5.0 + DistanceUnit Kilometers with unchanged data rows and passes the DP unit check'
    scenarioSaved = $false
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-t500-summary.json')
  Log 'DONE'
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
exit $exitCode
