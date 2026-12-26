# STK09 format/sampling matrix (2026-12-27): isolate why ACCESS yields 0 windows for the
# missile .e carriers while DP loads them bit-perfectly and while an official-format .e
# (ctrl-covariance-relabel.e, v4.3 metres) produces windows for the same observer.
# Variables (physical trajectory identical within each pair of variants):
#   MIS_URUMQI_KM50  = missile-urumqi-clean50.e   (stk.v.5.0 + DistanceUnit Kilometers, 0.1s x 9001 rows)  [known: 0 windows]
#   MIS_URUMQI_M43   = missile-urumqi-m43.e       (stk.v.4.3 metres, no DistanceUnit line, same 0.1s rows x1000)
#   MIS_URUMQI_KM60  = missile-urumqi-km60.e      (same v5.0+km header, decimated to 60s x 16 rows)
#   MIS_COVCTRL      = ctrl-covariance-relabel.e  (official stk.v.4.3 metres, 60s x 361 rows)             [known: 2 windows]
#   MIS_COV_KM50     = ctrl-covariance-km50.e     (same cov data /1000 -> km, v5.0+DistanceUnit header, 60s)
# Access at stage 0 (ALL four observer constraints disabled) from the 3 BSPACE observers.
# Reading (stage-0 windows): KM50=0 + M43>0  => header format is the determinant;
#                            KM50=0 + KM60>0 => sampling density is the determinant;
#                            COV_KM50=0 vs COVCTRL>0 => v5.0+DistanceUnit header breaks access.
# All constraints restored; scenario NEVER saved.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk09-matrix.log'
$ExpectedChildren = 17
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
function Set-AllOff($obs, $obsName) {
  $ac = $obs.AccessConstraints
  $r = $ac.Item(1); $r.EnableMin = $false; $r.EnableMax = $false
  $e = $ac.Item(2); $e.EnableMin = $false; $e.EnableMax = $false
  $w = $ac.Item(3); $w.EnableMax = $false
  $s = $ac.Item(4); $s.Angle = 0.0
  Log ('STAGE0 ' + $obsName + ' all four constraints disabled')
}
function Set-Original($obs, $obsName) {
  $ac = $obs.AccessConstraints
  $r = $ac.Item(1); $r.EnableMin = $true; $r.Min = 500.0; $r.EnableMax = $true; $r.Max = 12000.0
  $e = $ac.Item(2); $e.EnableMin = $true; $e.Min = -60.0; $e.EnableMax = $true; $e.Max = 60.0
  $w = $ac.Item(3); $w.EnableMin = $false; $w.EnableMax = $true; $w.Max = 0.3
  $s = $ac.Item(4); $s.Angle = 30.0
  Log ('RESTORED ' + $obsName + ' original constraints')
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
  $cKM50 = New-EphSat $sc 'MIS_URUMQI_KM50' ($DELIV + '\missile-urumqi-clean50.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $cKM50.pos -or [Math]::Abs($cKM50.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: KM50 unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK KM50'
  $cM43 = New-EphSat $sc 'MIS_URUMQI_M43' ($DELIV + '\missile-urumqi-m43.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $cM43.pos -or [Math]::Abs($cM43.pos[0] - (-4355.672929)) -gt 0.001) { Log ('ABORT: M43 unit check x=' + $cM43.pos[0]); $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK M43'
  $cKM60 = New-EphSat $sc 'MIS_URUMQI_KM60' ($DELIV + '\missile-urumqi-km60.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $cKM60.pos -or [Math]::Abs($cKM60.pos[0] - (-4355.672929)) -gt 0.001) { Log ('ABORT: KM60 unit check x=' + $cKM60.pos[0]); $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK KM60'
  $cCOV = New-EphSat $sc 'MIS_COVCTRL' ($DELIV + '\ctrl-covariance-relabel.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $cCOV.pos -or [Math]::Abs($cCOV.pos[0] - (-6450.33924560369)) -gt 0.001) { Log 'ABORT: COVCTRL unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK COVCTRL'
  $cCOVKM = New-EphSat $sc 'MIS_COV_KM50' ($DELIV + '\ctrl-covariance-km50.e') '22 Dec 2026 00:00:00.000'
  if ($null -eq $cCOVKM.pos -or [Math]::Abs($cCOVKM.pos[0] - (-6450.33924560369)) -gt 0.001) { Log ('ABORT: COV_KM50 unit check x=' + $cCOVKM.pos[0]); $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK COV_KM50'
  # in-session baseline (constraints as loaded): DSAT_BSPACE x CARBSAR_COPY = 5 (STK04 baseline)
  $base = Compute-Access ($sc.Children.Item('DSAT_BSPACE')) 'DSAT_BSPACE' ($sc.Children.Item('CARBSAR_COPY')) 'CARBSAR_COPY'
  if ($base.windows -ne 5) { Log ('ABORT: baseline expected 5 got ' + $base.windows); $app.Quit(); exit 7 }
  Log 'BASELINE-OK DSAT_BSPACE x CARBSAR_COPY windows=5'
  # --- matrix: stage-0 (all constraints off) access, 3 observers x 5 carriers ---
  $matrix = New-Object System.Collections.ArrayList
  foreach ($obsName in @('A0176_BSPACE','DSAT_BSPACE','A0174_BSPACE')) {
    $obs = $sc.Children.Item($obsName)
    Set-AllOff $obs $obsName
    foreach ($cv in @(
      @('MIS_URUMQI_KM50', $cKM50.sat),
      @('MIS_URUMQI_M43',  $cM43.sat),
      @('MIS_URUMQI_KM60', $cKM60.sat),
      @('MIS_COVCTRL',     $cCOV.sat),
      @('MIS_COV_KM50',    $cCOVKM.sat))) {
      $acc = Compute-Access $obs ($obsName + '(st0)') $cv[1] $cv[0]
      [void]$matrix.Add(@{ observer=$obsName; carrier=$cv[0]; stage=0; windows=$acc.windows; totalSec=$acc.totalSec; intervals=$acc.ivs })
    }
    Set-Original $obs $obsName
  }
  ConvertTo-Json -InputObject @{
    purpose = 'STK09 format/sampling matrix: stage-0 (constraint-free) access vs 5 StkExternal carriers isolating header format (v5.0+DistanceUnit vs v4.3 metres) and sampling density (0.1s vs 60s); physical trajectories unchanged within variant pairs'
    scenarioSaved = $false
    baseline = @{ pair = 'DSAT_BSPACE x CARBSAR_COPY'; windows = $base.windows; totalSec = $base.totalSec }
    matrix = $matrix.ToArray()
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-matrix-summary.json')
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
