# STK07 v2 (2026-12-27): fix missile ephemeris loading and re-run the offset check.
# v1 finding (stk07-probe-bare.log): after scenario reload both missiles carry NO data
# (unconstrained bare-satellite access = 0 windows, DP J2000 rows empty), so the v1
# "0 windows" was a missing-data artifact, NOT a geometry verdict.
# v2 fixes: explicitly reset each missile's external-propagator Filename (build-sc2.ps1
# precedent, same interop cast) and Propagate, verify DP J2000 rows match the .e files,
# then re-run: sanity A0176_DCONE x MIS0 (offset 0), main A0176_DCONE x T500 with export,
# side evidences DSAT/A0174_DCONE x T500, and the geocentric-radial nadir-angle probe at
# the software window samples. Scenario loaded unmodified; never saved.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500-v2.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
$CSTR_DCONE = 'ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited'
function Get-ExtProp($mis) {
  $mis.SetTrajectoryType(6)
  return [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
}
function Load-Missile($mis, $name, $efile) {
  $mt = Get-ExtProp $mis
  Log ('FILENAME-OLD ' + $name + ': ' + $mt.Filename)
  $mt.Filename = $efile
  Log ('FILENAME-NEW ' + $name + ': ' + $mt.Filename)
  $mt.Propagate()
  Log ('PROP-OK ' + $name)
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
function Export-Pair($sc, $obsName, $tgtName, $cstrText) {
  $res = @{ ok = $false; windows = -1; computeMs = -1; totalSec = $null; firstStart = ''; firstEnd = ''; error = '' }
  $sw = [System.Diagnostics.Stopwatch]::StartNew()
  try {
    $obs = $sc.Children.Item($obsName)
    $tgt = $sc.Children.Item($tgtName)
    $a = $obs.GetAccessToObject($tgt)
    $a.ComputeAccess()
    $n = $a.ComputedAccessIntervalTimes.Count
    $ivs = @()
    if ($n -gt 0) {
      $arr = $a.ComputedAccessIntervalTimes.ToArray([int]0, [int]$n)
      for ($i = 0; $i -lt $n; $i++) { $ivs += ,@([string]$arr[$i,0], [string]$arr[$i,1]) }
    }
    $sw.Stop()
    $total = 0.0; $parseOk = $true
    foreach ($iv in $ivs) {
      $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
      if ($null -eq $s -or $null -eq $e) { $parseOk = $false } else { $total += ($e - $s).TotalSeconds }
    }
    if ($ivs.Count -gt 0) { $res.firstStart = $ivs[0][0]; $res.firstEnd = $ivs[0][1] }
    $res.ok = $true; $res.windows = $n; $res.computeMs = $sw.ElapsedMilliseconds
    if ($parseOk) { $res.totalSec = [Math]::Round($total, 3) }
    Log ('PAIR-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' computeMs=' + $res.computeMs + ' totalSec=' + $res.totalSec)
    return @{ res = $res; ivs = $ivs }
  } catch {
    $sw.Stop()
    $res.error = $_.Exception.Message
    Log ('ACCESS-FAIL ' + $obsName + ' x ' + $tgtName + ' : ' + $res.error)
    return @{ res = $res; ivs = @() }
  }
}
$summary = New-Object System.Collections.ArrayList
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
$app = $null
try {
  $asmObj = [Reflection.Assembly]::LoadFrom("$PIA\AGI.STKObjects.Interop.dll")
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
  # --- fix offset-0 missile data ---
  $mis0 = $sc.Children.Item('MISSILE_HONOLULU')
  Load-Missile $mis0 'MISSILE_HONOLULU' ($DELIV + '\missile-honolulu.e')
  $p0 = Try-Pos $mis0 'MISSILE_HONOLULU' '22 Dec 2026 00:00:00.000'
  # expected from missile-honolulu.e row t=0: -4355.672929 -2216.748622 4087.039517
  # --- build T500 missile ---
  $mis = $sc.Children.New(13, 'MISSILE_HONOLULU_T500')
  Load-Missile $mis 'MISSILE_HONOLULU_T500' ($DELIV + '\missile-honolulu-t500.e')
  $pT0 = Try-Pos $mis 'MISSILE_HONOLULU_T500' '22 Dec 2026 00:08:20.000'
  # expected from missile-honolulu-t500.e row t=0: -4355.672929 -2216.748622 4087.039517
  # --- accesses ---
  $r0 = Export-Pair $sc 'A0176_DCONE' 'MISSILE_HONOLULU' $CSTR_DCONE
  $r0.res.pair = 'A0176_DCONE x MISSILE_HONOLULU (offset 0, v2 with data)'
  [void]$summary.Add($r0.res)
  $r1 = Export-Pair $sc 'A0176_DCONE' 'MISSILE_HONOLULU_T500' $CSTR_DCONE
  $r1.res.pair = 'A0176_DCONE x MISSILE_HONOLULU_T500'
  [void]$summary.Add($r1.res)
  foreach ($o in @('DSAT_DCONE','A0174_DCONE')) {
    $r = Export-Pair $sc $o 'MISSILE_HONOLULU_T500' $CSTR_DCONE
    $r.res.pair = ($o + ' x MISSILE_HONOLULU_T500 (side)')
    [void]$summary.Add($r.res)
  }
  # --- export main pair file ---
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK07 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : v2 (missile external ephemeris explicitly re-loaded and propagated before Access; v1 was missing-data artifact, see stk07-run-t500-v2.log)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Pair         : A0176_DCONE -> MISSILE_HONOLULU_T500')
  [void]$sb.AppendLine('TargetEphem  : missile-honolulu-t500.e (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
  [void]$sb.AppendLine('Constraints  : ' + $CSTR_DCONE)
  [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
  [void]$sb.AppendLine('ComputeMs    : ' + $r1.res.computeMs)
  [void]$sb.AppendLine('Windows      : ' + $r1.res.windows)
  if ($null -ne $r1.res.totalSec) { [void]$sb.AppendLine('TotalSec     : ' + $r1.res.totalSec) } else { [void]$sb.AppendLine('TotalSec     : n/a') }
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
  # --- nadir-angle probe at software window samples (now with data) ---
  $sat = $sc.Children.Item('A0176_DCONE')
  $dpS = $sat.DataProviders.Item('Cartesian Position').Group.Item([int]10)
  $dpM = $mis.DataProviders.Item('Cartesian Position').Group.Item([int]10)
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
    runVersion = 'v2 (missiles explicitly re-loaded from .e and propagated before Access/DP)'
    pair = 'A0176_DCONE x MISSILE_HONOLULU_T500'
    band = 'software ring-cone theta [59,79] deg (geocentric radial); STK constraint ElevationAngle [11,31] deg (geodetic horizon)'
    softwareWindow = '2026-12-22 00:33:14 ~ 00:36:11 UTC (177s), software alphaDeg 59.05~59.40 at 5 interior samples (STK07-check-T500-*)'
    formula = 'nadirAngleDeg = arccos(dot(-r_sat_hat, LOS_hat)); elevRadialDeg = 90 - nadirAngleDeg'
    samples = $rows.ToArray()
    computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-geom-probe.json')
  ConvertTo-Json -InputObject @{
    runVersion = 'v2'; results = $summary.ToArray()
    mis0T0Pos = $p0; t500T0Pos = $pT0
    note = 'v1 (stk07-run-t500.log) was invalid: missiles had no ephemeris data after scenario reload; v2 explicitly reloads .e via IAgVePropagatorStkExternal.Filename + Propagate (build-sc2.ps1 precedent)'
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
