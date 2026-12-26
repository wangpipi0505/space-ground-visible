# STK09 control experiment (2026-12-27): can STK Access produce ANY window against an
# StkExternal-carried target in this environment?
# Evidence so far: every access whose TARGET was an StkExternal satellite (stk.v.4.3/.5.0 .e)
# returned 0 windows (BMISSILE 6 pairs clean AND sun-ablated; DCONE offset-0; DCONE T500),
# while every access against SGP4/classical targets returned the expected windows.
# This run builds the missing positive control: target = MIS_COVCTRL, a satellite carrying
# ctrl-covariance-relabel.e (= official AGI training ephemeris Covariance_Example.e, data rows
# byte-identical, ScenarioEpoch relabeled into the scenario period; 0..21600 s span covers the
# whole 2 h scenario; DP unit check -6450.33924560369 km must match the official row 1, the
# same value stk07-diag-prop.log verified). If controls yield windows, StkExternal access works
# and the BMISSILE zeroes are geometry/constraint verdicts; if even the control is 0, StkExternal
# targets cannot produce access here and all such 0-window evidence must be regraded.
# Baseline re-validated in-session: DSAT_BSPACE x CARBSAR_COPY = 5 windows (STK04, sun=30).
# Scenario is NEVER saved; the only in-memory modification is the sun ablation on observers
# for the control accesses, restored afterwards.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk09-ctrl-stkext.log'
$EPH_UR = $DELIV + '\missile-urumqi-clean50.e'
$EPH_HO = $DELIV + '\missile-honolulu-clean50.e'
$EPH_CV = $DELIV + '\ctrl-covariance-relabel.e'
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
function Find-SunConstraint($obs, $obsName) {
  # constraint .Name is empty in this environment (stk04 evidence); LOSSunExclusion is the
  # item whose Angle is a non-empty number (BSPACE items: idx0 empty, 1 Range, 2 ElevAngle,
  # 3 AngularRate, 4 LOSSunExclusion Angle=30)
  $ac = $obs.AccessConstraints
  for ($i = 0; $i -lt $ac.Count; $i++) {
    $c = $ac.Item([int]$i)
    $ang = $null
    try { $ang = $c.Angle } catch { }
    if ($null -ne $ang -and "$ang" -ne '') { Log ('SUN-FOUND ' + $obsName + ' idx=' + $i + ' Angle=' + $ang); return @{ c = $c; idx = $i } }
  }
  return $null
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
    Log ('ACCESS-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' totalSec=' + [Math]::Round($total, 3))
    foreach ($iv in $ivs) { Log ('ACCESS-IV ' + $obsName + ' x ' + $tgtName + '  ' + $iv[0] + ' -> ' + $iv[1]) }
    return @{ windows = $n; ivs = $ivs; totalSec = [Math]::Round($total, 3) }
  } catch { Log ('ACCESS-ERR ' + $obsName + ' x ' + $tgtName + ' : ' + $_.Exception.Message); return @{ windows = -1; ivs = @(); totalSec = $null } }
}
function Export-Pair($grp, $obsName, $tgtName, $carrier, $acc, $note, $fname) {
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK09 Control Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('RunVersion   : STK09 StkExternal-target positive control. ' + $note)
  [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
  [void]$sb.AppendLine('Group        : ' + $grp)
  [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
  [void]$sb.AppendLine('CarrierObject: ' + $carrier)
  [void]$sb.AppendLine('Constraints  : ' + $CSTR_BSPACE)
  [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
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
  # missile carriers (v9 + unit checks)
  $sUr = New-EphSat $sc 'MIS_URUMQI_EPH0' $EPH_UR '22 Dec 2026 00:00:00.000'
  if ($null -eq $sUr.pos -or [Math]::Abs($sUr.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: urumqi unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK urumqi x=-4355.672929 km'
  $sHo = New-EphSat $sc 'MIS_HONOLULU_EPH0' $EPH_HO '22 Dec 2026 00:00:00.000'
  if ($null -eq $sHo.pos -or [Math]::Abs($sHo.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: honolulu unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK honolulu x=-4355.672929 km'
  # control carrier: official sample, epoch relabeled; official row1 x=-6.45033924560369E+06 m
  $sCv = New-EphSat $sc 'MIS_COVCTRL' $EPH_CV '22 Dec 2026 00:00:00.000'
  if ($null -eq $sCv.pos -or [Math]::Abs($sCv.pos[0] - (-6450.33924560369)) -gt 0.001) { Log ('ABORT: covctrl unit check x=' + $sCv.pos[0]); $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK covctrl x=-6450.33924560369 km (official sample row 1)'
  [void](Try-Pos $sCv.sat 'MIS_COVCTRL' '22 Dec 2026 01:00:00.000')   # mid-span data presence
  # baseline sanity
  $san0 = Compute-Access ($sc.Children.Item('A0176_DCONE')) 'A0176_DCONE' $sHo.sat 'MIS_HONOLULU_EPH0(offset0)'
  if ($san0.windows -ne 0) { Log ('ABORT: DCONE offset0 sanity got ' + $san0.windows); $app.Quit(); exit 7 }
  # in-session baseline re-validation: DSAT_BSPACE x CARBSAR_COPY = 5 with sun=30
  $base = Compute-Access ($sc.Children.Item('DSAT_BSPACE')) 'DSAT_BSPACE' ($sc.Children.Item('CARBSAR_COPY')) 'CARBSAR_COPY'
  if ($base.windows -ne 5) { Log ('ABORT: DSAT_BSPACE x CARBSAR_COPY expected 5 got ' + $base.windows); $app.Quit(); exit 7 }
  Log 'BASELINE-OK DSAT_BSPACE x CARBSAR_COPY windows=5'
  # --- control A: same pair with sun ablated (superset expected) ---
  $obsD = $sc.Children.Item('DSAT_BSPACE')
  $sunD = Find-SunConstraint $obsD 'DSAT_BSPACE'
  $sunD.c.Angle = 0.0
  Log ('ABLATE DSAT_BSPACE Angle->0 readback=' + (($obsD.AccessConstraints.Item([int]$sunD.idx)).Angle))
  $ctrlA = Compute-Access $obsD 'DSAT_BSPACE(sun0)' ($sc.Children.Item('CARBSAR_COPY')) 'CARBSAR_COPY'
  Export-Pair 'CTRL_SUNABLATE' 'DSAT_BSPACE' 'CARBSAR_COPY' 'CARBSAR_COPY(scene SGP4)' $ctrlA 'Sun-ablation superset of the 5-window baseline; validates observer access machinery in-session.' 'STK09_CTRL_SUNABLATE_DSAT_BSPACE__CARBSAR_COPY.txt'
  # --- control B: StkExternal-carried target MIS_COVCTRL, sun ablated on each BSPACE observer ---
  $ctrlB = @{}
  foreach ($obsName in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE')) {
    $obs = $sc.Children.Item($obsName)
    if ($obsName -ne 'DSAT_BSPACE') {
      $sx = Find-SunConstraint $obs $obsName
      $sx.c.Angle = 0.0
      Log ('ABLATE ' + $obsName + ' Angle->0 readback=' + (($obs.AccessConstraints.Item([int]$sx.idx)).Angle))
    }
    $acc = Compute-Access $obs ($obsName + '(sun0)') $sCv.sat 'MIS_COVCTRL'
    $ctrlB[$obsName] = $acc
    Export-Pair 'CTRL_STKEXT' $obsName 'MIS_COVCTRL' 'MIS_COVCTRL(official AGI sample .e, epoch relabeled into scenario period, span 0..21600 s)' $acc 'Positive control for StkExternal-target access: if this yields windows, StkExternal targets can produce access and the BMISSILE zeroes are geometry/constraint verdicts; if 0, StkExternal targets cannot produce access here.' ('STK09_CTRL_STKEXT_' + $obsName + '__MIS_COVCTRL.txt')
  }
  # --- control C: sun as-loaded (30) on A0176_BSPACE x MIS_COVCTRL ---
  $obsA = $sc.Children.Item('A0176_BSPACE')
  $sunA = Find-SunConstraint $obsA 'A0176_BSPACE'
  $sunA.c.Angle = 30.0
  Log ('RESTORE A0176_BSPACE Angle=30 readback=' + (($obsA.AccessConstraints.Item([int]$sunA.idx)).Angle))
  $ctrlC = Compute-Access $obsA 'A0176_BSPACE(sun30)' $sCv.sat 'MIS_COVCTRL'
  Export-Pair 'CTRL_STKEXT' 'A0176_BSPACE' 'MIS_COVCTRL' 'MIS_COVCTRL(official AGI sample .e)' $ctrlC 'Same as control B but with the scenario sun constraint restored (30 deg); isolates the sun effect on the control.' 'STK09_CTRL_STKEXT_A0176_BSPACE_SUN30__MIS_COVCTRL.txt'
  # restore sun on remaining observers
  foreach ($obsName in @('DSAT_BSPACE','A0174_BSPACE')) {
    $obs = $sc.Children.Item($obsName)
    $sx = Find-SunConstraint $obs $obsName
    $sx.c.Angle = 30.0
    Log ('RESTORE ' + $obsName + ' Angle=30 readback=' + (($obs.AccessConstraints.Item([int]$sx.idx)).Angle))
  }
  ConvertTo-Json -InputObject @{
    purpose = 'STK09 control: is STK Access able to produce windows against an StkExternal-carried target at all (MIS_COVCTRL = official AGI sample ephemeris, epoch relabeled, DP unit check -6450.33924560369 km passed)? Baselines: DSAT_BSPACE x CARBSAR_COPY = 5 (sun=30) and sun-ablated superset.'
    scenarioSaved = $false
    baseline = @{ pair = 'DSAT_BSPACE x CARBSAR_COPY'; sun = 30; windows = $base.windows; totalSec = $base.totalSec }
    sunAblated = @{ pair = 'DSAT_BSPACE x CARBSAR_COPY'; sun = 0; windows = $ctrlA.windows; totalSec = $ctrlA.totalSec; intervals = $ctrlA.ivs }
    stkextControls = @(
      @{ observer = 'DSAT_BSPACE(sun0)'; target = 'MIS_COVCTRL'; windows = $ctrlB['DSAT_BSPACE'].windows; totalSec = $ctrlB['DSAT_BSPACE'].totalSec; intervals = $ctrlB['DSAT_BSPACE'].ivs },
      @{ observer = 'A0176_BSPACE(sun0)'; target = 'MIS_COVCTRL'; windows = $ctrlB['A0176_BSPACE'].windows; totalSec = $ctrlB['A0176_BSPACE'].totalSec; intervals = $ctrlB['A0176_BSPACE'].ivs },
      @{ observer = 'A0174_BSPACE(sun0)'; target = 'MIS_COVCTRL'; windows = $ctrlB['A0174_BSPACE'].windows; totalSec = $ctrlB['A0174_BSPACE'].totalSec; intervals = $ctrlB['A0174_BSPACE'].ivs },
      @{ observer = 'A0176_BSPACE(sun30)'; target = 'MIS_COVCTRL'; windows = $ctrlC.windows; totalSec = $ctrlC.totalSec; intervals = $ctrlC.ivs }
    )
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-ctrl-summary.json')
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
