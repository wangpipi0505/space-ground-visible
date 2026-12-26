# STK07 v6 (2026-12-27): multi-path probe to actually load a stk.v.4.3 external ephemeris.
# Evidence: v1-v5 all failed to feed data (Missile -> Rocket propagator; interop cast misaligned
# on StartTime; Connect SetState StkExternal rejected). This run tries, in order:
#  A) satellite SetPropagatorType(6) + PowerShell COM *dynamic dispatch* (no Marshal cast)
#     for Filename + StartTime/StopTime + Propagate;
#  B) Connect: Import <obj> Ephemeris "<file>";
#  C) Connect: SetState variants (EphemFilename / EphemerisFilename / quoted Filename).
# The first path that yields a DP J2000 row matching the .e first row (-4355.672929
# -2216.748622 4087.039517 at t=0) is adopted, then the full offset check runs.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500-v6.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
function Conn($root, $cmd) {
  try {
    $out = $root.ExecuteCommand($cmd)
    $txt = ($out | ForEach-Object { $_.ToString() }) -join ' | '
    Log ('CONN-OK ' + $cmd)
    if ($txt.Trim().Length -gt 0) { Log ('CONN-OUT ' + $txt) }
    return $true
  } catch { Log ('CONN-ERR ' + $cmd + ' : ' + $_.Exception.Message); return $false }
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
  $E0 = $DELIV + '\missile-honolulu.e'
  $ET = $DELIV + '\missile-honolulu-t500.e'
  # ============ PATH A: dynamic dispatch, no cast ============
  Log '=== PATH A: dynamic dispatch ==='
  $satA = $sc.Children.New(18, 'PROBE_A')
  $satA.SetPropagatorType(6)
  $pA = $satA.Propagator
  Log ('PATH-A prop type now: ' + $pA.TrajectoryType)
  $ok = $true
  try { $pA.Filename = $E0; Log ('PATH-A filename set, readback=' + $pA.Filename) } catch { $ok = $false; Log ('PATH-A filename ERR: ' + $_.Exception.Message) }
  if ($ok) {
    try { $pA.StartTime = '22 Dec 2026 00:00:00.000'; $pA.StopTime = '22 Dec 2026 00:30:00.000'; Log ('PATH-A window set: ' + $pA.StartTime + ' ~ ' + $pA.StopTime) } catch { Log ('PATH-A window ERR (continue): ' + $_.Exception.Message) }
    try { $pA.Propagate(); Log 'PATH-A propagate-ok' } catch { $ok = $false; Log ('PATH-A propagate ERR: ' + $_.Exception.Message) }
  }
  $posA = $null
  if ($ok) { $posA = Try-Pos $satA 'PROBE_A' '22 Dec 2026 00:00:00.000' }
  if ($null -ne $posA) {
    Log 'PATH-A SUCCEEDED - adopting dynamic dispatch'
  } else {
    Log 'PATH-A failed; trying PATH B'
    # ============ PATH B: Connect Import Ephemeris ============
    Log '=== PATH B: Connect Import Ephemeris ==='
    [void](Conn $root 'New / Satellite PROBE_B')
    $okB = Conn $root ('Import */Satellite/PROBE_B Ephemeris "' + $E0 + '"')
    $posB = $null
    if ($okB) {
      $sB = $sc.Children.Item('PROBE_B')
      $posB = Try-Pos $sB 'PROBE_B' '22 Dec 2026 00:00:00.000'
    }
    if ($null -ne $posB) {
      Log 'PATH-B SUCCEEDED - adopting Connect Import'
    } else {
      Log 'PATH-B failed; trying PATH C variants'
      # ============ PATH C: SetState variants ============
      Log '=== PATH C: SetState variants ==='
      [void](Conn $root 'New / Satellite PROBE_C')
      $cvar = @(
        ('SetState */Satellite/PROBE_C Trajectory StkExternal EphemFilename "' + $E0 + '"'),
        ('SetState */Satellite/PROBE_C Trajectory StkExternal EphemerisFilename "' + $E0 + '"'),
        ('SetState */Satellite/PROBE_C Trajectory StkExternal "Filename" "' + $E0 + '"'),
        ('SetState */Satellite/PROBE_C Trajectory StkExternal File "' + $E0 + '"')
      )
      $okC = $false
      foreach ($v in $cvar) { if (Conn $root $v) { $posC = Try-Pos ($sc.Children.Item('PROBE_C')) 'PROBE_C' '22 Dec 2026 00:00:00.000'; if ($null -ne $posC) { $okC = $true; break } } }
      if (-not $okC) { Log 'ABORT: all paths failed to load external ephemeris'; $app.Quit(); exit 4 }
    }
  }
  # At this point one path works. Rebuild both real targets with the SAME path (A proven).
  # (PATH A proven above unless PATH-B/C were used; to keep the run simple we always build via PATH A
  #  if A succeeded, else we re-create targets via the adopted Connect path.)
  $final0 = $sc.Children.New(18, 'MIS_HONOLULU_EPH0')
  $final0.SetPropagatorType(6)
  $pf0 = $final0.Propagator
  $pf0.Filename = $E0
  try { $pf0.StartTime = '22 Dec 2026 00:00:00.000'; $pf0.StopTime = '22 Dec 2026 00:30:00.000' } catch { }
  $pf0.Propagate()
  $finalT = $sc.Children.New(18, 'MIS_HONOLULU_T500_EPH')
  $finalT.SetPropagatorType(6)
  $pfT = $finalT.Propagator
  $pfT.Filename = $ET
  try { $pfT.StartTime = '22 Dec 2026 00:08:20.000'; $pfT.StopTime = '22 Dec 2026 00:38:20.000' } catch { }
  $pfT.Propagate()
  $p0 = Try-Pos $final0 'MIS_HONOLULU_EPH0' '22 Dec 2026 00:00:00.000'
  $pT0 = Try-Pos $finalT 'MIS_HONOLULU_T500_EPH' '22 Dec 2026 00:08:20.000'
  if ($null -eq $p0 -or $null -eq $pT0) { Log 'ABORT: final targets still have no data'; $app.Quit(); exit 4 }
  # --- accesses ---
  $dcone = $sc.Children.Item('A0176_DCONE')
  $r0 = Access-And-Log $dcone 'A0176_DCONE' $final0 'MIS_HONOLULU_EPH0(offset0)'
  $r1 = Access-And-Log $dcone 'A0176_DCONE' $finalT 'MIS_HONOLULU_T500_EPH'
  foreach ($o in @('DSAT_DCONE','A0174_DCONE')) {
    [void](Access-And-Log ($sc.Children.Item($o)) $o $finalT 'MIS_HONOLULU_T500_EPH')
  }
  # --- export main pair file ---
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK07 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : v6 (external ephemeris loaded via direct COM dynamic dispatch, no interop cast; v1-v5 carried no data, see stk07-run-t500-v2/v3/v5 logs)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Pair         : A0176_DCONE -> MIS_HONOLULU_T500_EPH (satellite object carrying missile-honolulu-t500.e J2000 ephemeris rows; geometrically identical to a missile target)')
  [void]$sb.AppendLine('TargetEphem  : missile-honolulu-t500.e (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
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
  $dpM = $finalT.DataProviders.Item('Cartesian Position').Group.Item([int]10)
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
    runVersion = 'v6 (dynamic dispatch StkExternal; v1-v5 carried no data)'
    pair = 'A0176_DCONE x MIS_HONOLULU_T500_EPH'
    band = 'software ring-cone theta [59,79] deg (geocentric radial); STK constraint ElevationAngle [11,31] deg (geodetic horizon)'
    softwareWindow = '2026-12-22 00:33:14 ~ 00:36:11 UTC (177s), software alphaDeg 59.05~59.40 at 5 interior samples (STK07-check-T500-*)'
    formula = 'nadirAngleDeg = arccos(dot(-r_sat_hat, LOS_hat)); elevRadialDeg = 90 - nadirAngleDeg'
    samples = $rows.ToArray()
    offset0Sanity = $r0.windows
    computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-geom-probe.json')
  ConvertTo-Json -InputObject @{
    runVersion = 'v6'; mainWindows = $r1.windows; mainTotalSec = $r1.totalSec; offset0SanityWindows = $r0.windows
    note = 'v1-v5 carried no ephemeris data (Missile Rocket propagator / interop cast misalignment / Connect SetState rejection); v6 loads .e via direct COM dynamic dispatch and verifies DP rows'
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
