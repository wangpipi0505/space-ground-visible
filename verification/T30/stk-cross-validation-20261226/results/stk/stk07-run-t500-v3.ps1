# STK07 v3 (2026-12-27): carry the ballistic .e ephemeris on SATELLITE objects instead of
# Missile objects. Evidence so far (stk07-run-t500-v2.log, probe-bare.log, .mi inspection):
# Missile objects never actually loaded the .e data (saved .mi = Rocket propagator, DP empty,
# unconstrained access 0) - the v1/v2 0-window results were missing-data artifacts.
# Satellite + SetPropagatorType(ePropagatorStkExternal=6) has a proven precedent in this
# scenario (CARBSAR_COPY via SGP4 cast produced windows). Geometry of an Access target is
# identical (same J2000 ephemeris rows); only the object-type label differs.
# Steps: verify offset-0 ephemeris loads with DP row t=0 matching the .e first row
# (-4355.672929 -2216.748622 4087.039517 km), then run sanity/main/side accesses and the
# nadir-angle probe. Scenario loaded unmodified; never saved.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500-v3.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
$CSTR_DCONE = 'ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited'
function New-EphSatellite($sc, $name, $efile, $tStart, $tStop) {
  $sat = $sc.Children.New(18, $name)
  $sat.SetPropagatorType(6)   # ePropagatorStkExternal
  $sp = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($sat.Propagator), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
  $sp.Filename = $efile
  Log ('EPH-SAT ' + $name + ' filename=' + $sp.Filename)
  # v4: set the propagation window to the ephemeris coverage (default window was empty/wrong;
  # IAgVePropagatorStkExternal has StartTime/StopTime/Override members)
  $sp.StartTime = $tStart
  $sp.StopTime = $tStop
  Log ('EPH-SAT ' + $name + ' start=' + $sp.StartTime + ' stop=' + $sp.StopTime)
  $sp.Propagate()
  Log ('EPH-SAT ' + $name + ' propagate-ok')
  return $sat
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
  # --- offset-0 ephemeris as satellite target (validates the .e loading path) ---
  $s0 = New-EphSatellite $sc 'MISSILE_HONOLULU_EPH' ($DELIV + '\missile-honolulu.e') '22 Dec 2026 00:00:00.000' '22 Dec 2026 00:30:00.000'
  $p0 = Try-Pos $s0 'MISSILE_HONOLULU_EPH' '22 Dec 2026 00:00:00.000'
  if ($null -eq $p0) { Log 'ABORT: offset-0 ephemeris still has no DP data; .e format itself rejected'; $app.Quit(); exit 4 }
  # --- T500 ephemeris as satellite target ---
  $sT = New-EphSatellite $sc 'MISSILE_HONOLULU_T500_EPH' ($DELIV + '\missile-honolulu-t500.e') '22 Dec 2026 00:08:20.000' '22 Dec 2026 00:38:20.000'
  $pT0 = Try-Pos $sT 'MISSILE_HONOLULU_T500_EPH' '22 Dec 2026 00:08:20.000'
  if ($null -eq $pT0) { Log 'ABORT: T500 ephemeris has no DP data'; $app.Quit(); exit 4 }
  # --- accesses ---
  $dcone = $sc.Children.Item('A0176_DCONE')
  $r0 = Access-And-Log $dcone 'A0176_DCONE' $s0 'MISSILE_HONOLULU_EPH(offset0)'
  $r1 = Access-And-Log $dcone 'A0176_DCONE' $sT 'MISSILE_HONOLULU_T500_EPH'
  foreach ($o in @('DSAT_DCONE','A0174_DCONE')) {
    [void](Access-And-Log ($sc.Children.Item($o)) $o $sT 'MISSILE_HONOLULU_T500_EPH')
  }
  # --- export main pair file ---
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK07 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : v4 (satellite StkExternal with explicit StartTime/StopTime at ephemeris coverage; v1/v2 Missile runs and v3 default-window run had no data, see logs)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Pair         : A0176_DCONE -> MISSILE_HONOLULU_T500_EPH (target = satellite object carrying missile-honolulu-t500.e J2000 ephemeris rows; geometrically identical to missile target)')
  [void]$sb.AppendLine('TargetEphem  : missile-honolulu-t500.e (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
  [void]$sb.AppendLine('Constraints  : ' + $CSTR_DCONE)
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
  $dpM = $sT.DataProviders.Item('Cartesian Position').Group.Item([int]10)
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
    runVersion = 'v4 (satellite StkExternal with explicit StartTime/StopTime at ephemeris coverage)'
    pair = 'A0176_DCONE x MISSILE_HONOLULU_T500_EPH'
    band = 'software ring-cone theta [59,79] deg (geocentric radial); STK constraint ElevationAngle [11,31] deg (geodetic horizon)'
    softwareWindow = '2026-12-22 00:33:14 ~ 00:36:11 UTC (177s), software alphaDeg 59.05~59.40 at 5 interior samples (STK07-check-T500-*)'
    formula = 'nadirAngleDeg = arccos(dot(-r_sat_hat, LOS_hat)); elevRadialDeg = 90 - nadirAngleDeg'
    samples = $rows.ToArray()
    offset0Sanity = $r0.windows
    computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-geom-probe.json')
  ConvertTo-Json -InputObject @{
    runVersion = 'v4'; mainWindows = $r1.windows; mainTotalSec = $r1.totalSec; offset0SanityWindows = $r0.windows
    note = 'v1/v2 Missile-object runs and v3 default-window run were invalid (no ephemeris data); v4 sets IAgVePropagatorStkExternal.StartTime/StopTime to the ephemeris coverage'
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
