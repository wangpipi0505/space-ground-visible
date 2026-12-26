# STK07 v8 (2026-12-27): clean-ephemeris offset check.
# Diagnostic chain (stk07-diag-prop.log) proved the loading METHOD correct: satellite
# ePropagatorStkExternal + Filename + Propagate loads the STK training ephemeris fine
# (DP row matched the sample line-for-line). Our STK03 .e files carry two headers the
# official stk.v.4.3 sample does not have (DistanceUnit line + '#' comment lines inside
# EphemerisTimePosVel) and the parser silently rejects them. stk07_clean_ephem.py produced
# clean variants: X = stk.v.4.3 no DistanceUnit no comments; Y = stk.v.5.0 with DistanceUnit.
# This run: load X (fallback Y), verify DP rows against the .e first row, then run the full
# offset check (sanity offset-0, main A0176_DCONE x T500 with export, side DSAT/A0174,
# nadir-angle probe). Scenario loaded unmodified; never saved.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500-v8.log'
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
  # --- probe: variant X (stk.v.4.3 clean) ---
  $probe = New-EphSat $sc 'PROBE_V8X' ($DELIV + '\missile-honolulu-t500-clean.e') '22 Dec 2026 00:08:20.000'
  $ephFile = $DELIV + '\missile-honolulu-t500-clean.e'
  $ephVariant = 'X (stk.v.4.3, no DistanceUnit line, no comment lines)'
  $ephStart = '22 Dec 2026 00:08:20.000'
  if ($null -eq $probe.pos) {
    Log 'variant X empty; trying variant Y (stk.v.5.0 with DistanceUnit)'
    $probe = New-EphSat $sc 'PROBE_V8Y' ($DELIV + '\missile-honolulu-t500-clean50.e') '22 Dec 2026 00:08:20.000'
    $ephFile = $DELIV + '\missile-honolulu-t500-clean50.e'
    $ephVariant = 'Y (stk.v.5.0, with DistanceUnit, no comment lines)'
    if ($null -eq $probe.pos) { Log 'ABORT: both clean variants rejected'; $app.Quit(); exit 4 }
  }
  Log ('ADOPTED variant: ' + $ephVariant)
  # remove probe, rebuild final targets with adopted variant
  [void]($sc.Children.Unload('Satellite/PROBE_V8X'))
  # offset-0 clean target
  $clean0 = $DELIV + '\missile-honolulu-clean.e'
  $s0 = New-EphSat $sc 'MIS_HONOLULU_EPH0' $clean0 '22 Dec 2026 00:00:00.000'
  if ($null -eq $s0.pos) { Log 'ABORT: offset-0 clean ephemeris has no data'; $app.Quit(); exit 4 }
  # T500 clean target (reuse probe if same file, else rebuild)
  if ($ephFile -like '*t500-clean.e') { $sT = $probe } else { $sT = New-EphSat $sc 'MIS_HONOLULU_T500_EPH' $ephFile '22 Dec 2026 00:08:20.000' }
  if ($null -eq $sT.pos) { Log 'ABORT: T500 clean ephemeris has no data'; $app.Quit(); exit 4 }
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
  [void]$sb.AppendLine('RunVersion   : v8 (ephemeris header cleaned to the official stk.v.4.3 keyword set; v1-v7 runs carried no data because the STK03 header DistanceUnit line + # comment lines were silently rejected, see stk07-diag-prop.log)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Pair         : A0176_DCONE -> MIS_HONOLULU_T500_EPH (satellite object carrying the ballistic .e J2000 ephemeris rows; geometrically identical to a missile target)')
  [void]$sb.AppendLine('TargetEphem  : ' + (Split-Path $ephFile -Leaf) + ' (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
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
    runVersion = 'v8 (ephemeris header cleaned to official stk.v.4.3 keyword set; method = satellite ePropagatorStkExternal, proven by loading the STK training sample in stk07-diag-prop.log)'
    ephemerisVariant = $ephVariant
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
    runVersion = 'v8'; mainWindows = $r1.windows; mainTotalSec = $r1.totalSec; offset0SanityWindows = $r0.windows
    ephemerisVariant = $ephVariant
    note = 'v1-v7 carried no data: STK03 .e headers (DistanceUnit line + # comments in EphemerisTimePosVel) silently rejected by the stk.v.4.3 parser; loading method verified with the official training ephemeris first'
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
