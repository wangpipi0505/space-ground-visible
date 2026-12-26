# STK09 ablation experiment (2026-12-27): prove which constraint zeroes the BMISSILE pairs.
# Main run (stk09-run-bmissile.ps1): 6 pairs = 0 windows on REAL ballistic ephemerides while
# the geometry probe shows LOS never Earth-blocked and Range/ElevationAngle/AngularRate all
# in-band on mid-trajectory stretches - suspicion: LOSSunExclusion 30 deg is the sole blocker.
# Ablation: set each BSPACE observer's LOSSunExclusion Angle 30 -> 0 (never excludes; the only
# in-memory modification in any STK09 run), recompute the same 6 pairs, export intervals.
# If windows appear, the sun constraint alone is proven to zero the pairs. Angle is restored
# to 30 afterwards (cosmetic only; scenario is NEVER saved). Also dumps raw J2000 positions
# (60 s grid + ablated window edges) for the off-line LOS-sun-angle computation in Python.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk09-ablate-sun.log'
$EPH_UR = $DELIV + '\missile-urumqi-clean50.e'
$EPH_HO = $DELIV + '\missile-honolulu-clean50.e'
$ExpectedChildren = 17
$CSTR_BSPACE = 'Range Min 500 / Max 12000 km; ElevationAngle Min -60 / Max 60 deg; AngularRate Max 0.3 deg/s (EnableMin=false); LOSSunExclusion 30 deg'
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
  $sat = $sc.Children.New(18, $name)
  $sat.SetPropagatorType(6)
  $p = $sat.Propagator
  $p.Filename = $efile
  Log ('EPH ' + $name + ' filename=' + $p.Filename)
  $p.Propagate()
  $pos = Try-Pos $sat $name $epochCheck
  return @{ sat = $sat; pos = $pos }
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
    $total = 0.0
    foreach ($iv in $ivs) {
      $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
      if ($null -ne $s -and $null -ne $e) { $total += ($e - $s).TotalSeconds }
    }
    $totalR = [Math]::Round($total, 3)
    Log ('ACCESS-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' totalSec=' + $totalR)
    foreach ($iv in $ivs) { Log ('ACCESS-IV ' + $obsName + ' x ' + $tgtName + '  ' + $iv[0] + ' -> ' + $iv[1]) }
    return @{ windows = $n; ivs = $ivs; totalSec = $totalR }
  } catch { Log ('ACCESS-ERR ' + $obsName + ' x ' + $tgtName + ' : ' + $_.Exception.Message); return @{ windows = -1; ivs = @(); totalSec = $null } }
}
function Export-Pair($grp, $obsName, $tgtName, $carrier, $acc, $computeMs, $fname) {
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK09 Ablation Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : STK09 sun-ablation control experiment (LOSSunExclusion Angle set 30 -> 0 deg in memory on the OBSERVER ONLY; all other constraints unchanged: ' + $CSTR_BSPACE + '; scenario loaded unmodified and NEVER saved - on-disk objects keep 30 deg)')
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc')
  [void]$sb.AppendLine('Group        : ' + $grp)
  [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
  [void]$sb.AppendLine('CarrierObject: ' + $carrier + ' (satellite object carrying the ballistic .e J2000 rows, v9 method, DP unit check passed)')
  [void]$sb.AppendLine('Constraints  : ' + $CSTR_BSPACE + ' -- BUT LOSSunExclusion Angle=0 (ablated) for THIS export')
  [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
  [void]$sb.AppendLine('ComputeMs    : ' + $computeMs)
  [void]$sb.AppendLine('Windows      : ' + $acc.windows)
  if ($null -ne $acc.totalSec) { [void]$sb.AppendLine('TotalSec     : ' + $acc.totalSec) } else { [void]$sb.AppendLine('TotalSec     : n/a') }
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
# ---------------------------------------------------------------- main
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
$app = $null; $exitCode = 0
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
  if ($sc.Children.Count -ne $ExpectedChildren) { Log ('ABORT: children ' + $sc.Children.Count); $app.Quit(); exit 3 }
  # carriers (v9 method + unit checks)
  $sUr = New-EphSat $sc 'MIS_URUMQI_EPH0' $EPH_UR '22 Dec 2026 00:00:00.000'
  if ($null -eq $sUr.pos -or [Math]::Abs($sUr.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: urumqi unit check failed'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK urumqi x=-4355.672929 km'
  $sHo = New-EphSat $sc 'MIS_HONOLULU_EPH0' $EPH_HO '22 Dec 2026 00:00:00.000'
  if ($null -eq $sHo.pos -or [Math]::Abs($sHo.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: honolulu unit check failed'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK honolulu x=-4355.672929 km'
  # baseline sanity on a DCONE pair (untouched by ablation)
  $san0 = Compute-Access ($sc.Children.Item('A0176_DCONE')) 'A0176_DCONE' $sHo.sat 'MIS_HONOLULU_EPH0(offset0)'
  if ($san0.windows -ne 0) { Log ('ABORT: DCONE offset-0 sanity expected 0 got ' + $san0.windows); $app.Quit(); exit 7 }
  Log 'SANITY-MATCH A0176_DCONE x MIS_HONOLULU_EPH0 windows=0'
  # --- ablation: LOSSunExclusion 30 -> 0 on each BSPACE observer, recompute 6 pairs ---
  $ablRows = New-Object System.Collections.ArrayList
  $winEdges = New-Object System.Collections.ArrayList
  foreach ($obsName in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE')) {
    $obs = $sc.Children.Item($obsName)
    $ac = $obs.AccessConstraints
    # NOTE: constraint .Name comes back EMPTY in this environment (stk04 readback evidence),
    # so identify LOSSunExclusion positionally as the item whose Angle is a non-empty number
    # (Range/ElevationAngle/AngularRate expose Min/Max only; item list logged for evidence).
    $sun = $null; $sunIdx = -1
    $n = $ac.Count
    for ($i = 0; $i -lt $n; $i++) {
      $c = $ac.Item([int]$i)
      $nm = ''
      try { $nm = $c.Name } catch { }
      $ang = $null
      try { $ang = $c.Angle } catch { }
      $mn = $null; try { $mn = $c.Min } catch { }
      $mx = $null; try { $mx = $c.Max } catch { }
      Log ('CSTR-ITEM ' + $obsName + ' idx=' + $i + ' name=[' + $nm + '] Angle=[' + $ang + '] Min=[' + $mn + '] Max=[' + $mx + ']')
      if ($null -ne $ang -and "$ang" -ne '') { $sun = $c; $sunIdx = $i }
    }
    if ($null -eq $sun) { Log ('ABORT: LOSSunExclusion (Angle item) not found on ' + $obsName); $app.Quit(); exit 8 }
    $beforeAngle = $sun.Angle
    Log ('ABLATE ' + $obsName + ' LOSSunExclusion idx=' + $sunIdx + ' Angle ' + $beforeAngle + ' -> 0')
    $sun.Angle = 0.0
    $readback = ($ac.Item([int]$sunIdx)).Angle
    Log ('ABLATE-READBACK ' + $obsName + ' Angle=' + $readback)
    foreach ($tp in @(,@('MISSILE_URUMQI','MIS_URUMQI_EPH0',$sUr.sat)),@(,@('MISSILE_HONOLULU','MIS_HONOLULU_EPH0',$sHo.sat))) {
      $tgtName = $tp[0][0]; $carrier = $tp[0][1]; $satObj = $tp[0][2]
      $sw = [System.Diagnostics.Stopwatch]::StartNew()
      $acc = Compute-Access $obs $obsName $satObj $carrier
      $sw.Stop()
      $fname = 'STK09_ABLATE_NOSUN_' + $obsName + '__' + $tgtName + '.txt'
      Export-Pair 'BMISSILE_ABLATE_SUN0' $obsName $tgtName $carrier $acc $sw.ElapsedMilliseconds $fname
      foreach ($iv in $acc.ivs) {
        $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
        if ($null -ne $s) { [void]$winEdges.Add(@{ observer=$obsName; carrier=$carrier; kind='start'; sec=[int][Math]::Round(($s - [datetime] '2026-12-22 00:00:00').TotalSeconds) }) }
        if ($null -ne $e) { [void]$winEdges.Add(@{ observer=$obsName; carrier=$carrier; kind='end'; sec=[int][Math]::Round(($e - [datetime] '2026-12-22 00:00:00').TotalSeconds) }) }
      }
      [void]$ablRows.Add(@{ observer=$obsName; target=$tgtName; carrier=$carrier; sunAngleBeforeDeg=$beforeAngle; sunAngleSetDeg=0.0; sunAngleReadbackDeg=$readback; windows=$acc.windows; totalSec=$acc.totalSec; computeMs=$sw.ElapsedMilliseconds; file=$fname; intervals=$acc.ivs })
    }
    $sun.Angle = 30.0
    $rb2 = ($ac.Item([int]$sunIdx)).Angle
    Log ('RESTORE ' + $obsName + ' LOSSunExclusion Angle=30 readback=' + $rb2)
  }
  # --- raw position dump (60 s grid + ablated window edges) for off-line LOS-sun computation ---
  $posDump = New-Object System.Collections.ArrayList
  $spec = @(
    @('DSAT_BSPACE','MIS_URUMQI_EPH0',900),@('A0176_BSPACE','MIS_URUMQI_EPH0',900),@('A0174_BSPACE','MIS_URUMQI_EPH0',900),
    @('DSAT_BSPACE','MIS_HONOLULU_EPH0',1800),@('A0176_BSPACE','MIS_HONOLULU_EPH0',1800),@('A0174_BSPACE','MIS_HONOLULU_EPH0',1800)
  )
  $base = [datetime] '2026-12-22 00:00:00'
  foreach ($sp in $spec) {
    $obsName = $sp[0]; $carrier = $sp[1]; $endSec = $sp[2]
    $dpObs = ($sc.Children.Item($obsName)).DataProviders.Item('Cartesian Position').Group.Item([int]10)
    $dpTgt = $null
    if ($carrier -eq 'MIS_URUMQI_EPH0') { $dpTgt = $sUr.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) } else { $dpTgt = $sHo.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) }
    $secs = New-Object System.Collections.ArrayList
    for ($t = 0; $t -le $endSec; $t += 60) { [void]$secs.Add($t) }
    foreach ($we in $winEdges) {
      if ($we.observer -eq $obsName -and $we.carrier -eq $carrier) { [void]$secs.Add($we.sec); [void]$secs.Add($we.sec - 5); [void]$secs.Add($we.sec + 5) }
    }
    $rows = New-Object System.Collections.ArrayList
    foreach ($t in $secs) {
      if ($t -lt 0 -or $t -gt $endSec) { continue }
      $epoch = '22 Dec 2026 ' + $base.AddSeconds($t).ToString('HH:mm:ss') + '.000'
      $ro = $dpObs.ExecSingle($epoch); $rt = $dpTgt.ExecSingle($epoch)
      if ($ro.DataSets.Count -eq 0 -or $rt.DataSets.Count -eq 0) { Log ('POSDUMP-SKIP ' + $obsName + ' ' + $carrier + ' ' + $t); continue }
      $r = $ro.DataSets.GetRow(0); $tr = $rt.DataSets.GetRow(0)
      [void]$rows.Add(@{ sec=$t; obs=@([double]$r[1],[double]$r[2],[double]$r[3]); tgt=@([double]$tr[1],[double]$tr[2],[double]$tr[3]) })
    }
    Log ('POSDUMP ' + $obsName + ' x ' + $carrier + ' rows=' + $rows.Count)
    [void]$posDump.Add(@{ observer=$obsName; carrier=$carrier; coverageSec=@(0,$endSec); rows=$rows.ToArray() })
  }
  ConvertTo-Json -InputObject @{
    purpose = 'STK09 ablation: LOSSunExclusion 30->0 deg in memory on each BSPACE observer (restored after); recomputed BMISSILE 6 pairs; positions dumped for off-line LOS-sun-angle computation'
    scenarioSaved = $false
    sanity = @{ dconeOffset0Windows = $san0.windows }
    ablatedPairs = $ablRows.ToArray()
    windowEdges = $winEdges.ToArray()
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-ablate-summary.json')
  ConvertTo-Json -InputObject @{ note = 'raw J2000 positions (km) from Cartesian Position DP group 10, STK09 ablation run'; pairs = $posDump.ToArray() } -Depth 6 |
    Set-Content -Encoding UTF8 ($DELIV + '\stk09-ablate-pos.json')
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
