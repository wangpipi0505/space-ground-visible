# STK09 constraint decomposition (2026-12-27): identify which constraint zeroes the BMISSILE pairs.
# Evidence so far: (a) 6 pairs = 0 windows on real ephemerides (clean run); (b) sun ablation
# alone did NOT open windows; (c) geometry probe says Range/Elevation/AngularRate are all in-band
# on mid-trajectory stretches and LOS is never Earth-blocked; (d) positive control MIS_COVCTRL
# (official AGI .e, epoch relabeled) PRODUCES windows for A0176_BSPACE - so StkExternal targets
# can produce access and the machinery works. Contradiction => decompose: disable ALL constraints
# (pure geometry access), then re-enable one group at a time:
#   stage0 = all four disabled (LOS/geometry only)
#   stage1 = +Range(500..12000)   stage2 = +ElevationAngle(-60..60)
#   stage3 = +AngularRate(<=0.3)  stage4 = +LOSSunExclusion(30)  [= original scenario config]
# The stage where windows disappear is the binding constraint. Observers: A0176_BSPACE,
# DSAT_BSPACE, A0174_BSPACE x MIS_URUMQI_EPH0 / MIS_HONOLULU_EPH0. Constraints are restored to
# the original scenario values at the end (scenario NEVER saved). Raw positions dumped at any
# stage0 window edges for off-line validation of the probe math against STK-known windows.
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk09-ablate-all.log'
$EPH_UR = $DELIV + '\missile-urumqi-clean50.e'
$EPH_HO = $DELIV + '\missile-honolulu-clean50.e'
$EPH_CV = $DELIV + '\ctrl-covariance-relabel.e'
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
# BSPACE constraint items (positional, verified): 0=unknown/empty, 1=Range, 2=ElevationAngle, 3=AngularRate, 4=LOSSunExclusion
function Set-Stages($obs, $obsName, $stage) {
  $ac = $obs.AccessConstraints
  # restore originals first
  $r = $ac.Item(1); $r.EnableMin = $true; $r.Min = 500.0; $r.EnableMax = $true; $r.Max = 12000.0
  $e = $ac.Item(2); $e.EnableMin = $true; $e.Min = -60.0; $e.EnableMax = $true; $e.Max = 60.0
  $w = $ac.Item(3); $w.EnableMin = $false; $w.EnableMax = $true; $w.Max = 0.3
  $s = $ac.Item(4); $s.Angle = 30.0
  if ($stage -eq 0) {
    $r.EnableMin = $false; $r.EnableMax = $false
    $e.EnableMin = $false; $e.EnableMax = $false
    $w.EnableMax = $false
    $s.Angle = 0.0
  } elseif ($stage -eq 1) {
    $e.EnableMin = $false; $e.EnableMax = $false
    $w.EnableMax = $false
    $s.Angle = 0.0
  } elseif ($stage -eq 2) {
    $w.EnableMax = $false
    $s.Angle = 0.0
  } elseif ($stage -eq 3) {
    $s.Angle = 0.0
  } # stage4 = originals
  $r = $ac.Item(1); Log ('STAGE ' + $obsName + ' stage=' + $stage + ' Range[min=' + $r.EnableMin + '/' + $r.Min + ',max=' + $r.EnableMax + '/' + $r.Max + '] Elev[min=' + $e.EnableMin + '/' + $e.Min + ',max=' + $e.EnableMax + '/' + $e.Max + '] Rate[max=' + $w.EnableMax + '/' + $w.Max + '] Sun[Angle=' + ($ac.Item(4)).Angle + ']')
}
function Export-Stage($obsName, $tgtName, $stage, $acc, $fname) {
  $sb = New-Object System.Text.StringBuilder
  [void]$sb.AppendLine('STK09 Constraint Decomposition Access Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
  [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
  [void]$sb.AppendLine('Stage        : ' + $stage + ' (0=all four constraints disabled; 1=+Range 500-12000 km; 2=+ElevationAngle -60..60 deg; 3=+AngularRate <=0.3 deg/s; 4=+LOSSunExclusion 30 deg = original scenario config)')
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
  $sUr = New-EphSat $sc 'MIS_URUMQI_EPH0' $EPH_UR '22 Dec 2026 00:00:00.000'
  if ($null -eq $sUr.pos -or [Math]::Abs($sUr.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: urumqi unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK urumqi'
  $sHo = New-EphSat $sc 'MIS_HONOLULU_EPH0' $EPH_HO '22 Dec 2026 00:00:00.000'
  if ($null -eq $sHo.pos -or [Math]::Abs($sHo.pos[0] - (-4355.672929)) -gt 0.001) { Log 'ABORT: honolulu unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK honolulu'
  $sCv = New-EphSat $sc 'MIS_COVCTRL' $EPH_CV '22 Dec 2026 00:00:00.000'
  if ($null -eq $sCv.pos -or [Math]::Abs($sCv.pos[0] - (-6450.33924560369)) -gt 0.001) { Log 'ABORT: covctrl unit check'; $app.Quit(); exit 4 }
  Log 'UNIT-CHECK-OK covctrl'
  $stageRows = New-Object System.Collections.ArrayList
  $edgeSecs = New-Object System.Collections.ArrayList
  foreach ($obsName in @('A0176_BSPACE','DSAT_BSPACE','A0174_BSPACE')) {
    $obs = $sc.Children.Item($obsName)
    foreach ($stage in 0..4) {
      Set-Stages $obs $obsName $stage
      foreach ($tp in @(,@('MISSILE_URUMQI','MIS_URUMQI_EPH0',$sUr.sat)),@(,@('MISSILE_HONOLULU','MIS_HONOLULU_EPH0',$sHo.sat))) {
        $tgtName = $tp[0][0]; $carrier = $tp[0][1]; $satObj = $tp[0][2]
        $acc = Compute-Access $obs ($obsName + '(st' + $stage + ')') $satObj $carrier
        Export-Stage $obsName $tgtName $stage $acc ('STK09_DECOMP_' + $obsName + '__' + $tgtName + '_STAGE' + $stage + '.txt')
        foreach ($iv in $acc.ivs) {
          $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
          if ($null -ne $s) { [void]$edgeSecs.Add(@{ observer=$obsName; carrier=$carrier; stage=$stage; kind='start'; sec=[int][Math]::Round(($s - [datetime] '2026-12-22 00:00:00').TotalSeconds) }) }
          if ($null -ne $e) { [void]$edgeSecs.Add(@{ observer=$obsName; carrier=$carrier; stage=$stage; kind='end'; sec=[int][Math]::Round(($e - [datetime] '2026-12-22 00:00:00').TotalSeconds) }) }
        }
        [void]$stageRows.Add(@{ observer=$obsName; target=$tgtName; stage=$stage; windows=$acc.windows; totalSec=$acc.totalSec; intervals=$acc.ivs })
      }
    }
    # covctrl cross-check at stage 0 and 4 for A0176 only
    if ($obsName -eq 'A0176_BSPACE') {
      foreach ($stage in 0,4) {
        Set-Stages $obs $obsName $stage
        $acc = Compute-Access $obs ($obsName + '(st' + $stage + ')') $sCv.sat 'MIS_COVCTRL'
        Export-Stage $obsName 'MIS_COVCTRL' $stage $acc ('STK09_DECOMP_' + $obsName + '__MIS_COVCTRL_STAGE' + $stage + '.txt')
        [void]$stageRows.Add(@{ observer=$obsName; target='MIS_COVCTRL'; stage=$stage; windows=$acc.windows; totalSec=$acc.totalSec; intervals=$acc.ivs })
      }
    }
    Set-Stages $obs $obsName 4   # restore originals
    $ac = $obs.AccessConstraints
    Log ('RESTORED ' + $obsName + ' Range[max=' + ($ac.Item(1)).EnableMax + '/' + ($ac.Item(1)).Max + '] Elev[max=' + ($ac.Item(2)).EnableMax + '/' + ($ac.Item(2)).Max + '] Rate[max=' + ($ac.Item(3)).EnableMax + '/' + ($ac.Item(3)).Max + '] Sun=' + ($ac.Item(4)).Angle)
  }
  # position dump at stage-0 window edges (raw J2000, for off-line math validation vs STK-known windows)
  $posDump = New-Object System.Collections.ArrayList
  $base = [datetime] '2026-12-22 00:00:00'
  foreach ($obsName in @('A0176_BSPACE','DSAT_BSPACE','A0174_BSPACE')) {
    $dpObs = ($sc.Children.Item($obsName)).DataProviders.Item('Cartesian Position').Group.Item([int]10)
    foreach ($carrier in @('MIS_URUMQI_EPH0','MIS_HONOLULU_EPH0','MIS_COVCTRL')) {
      $dpTgt = $null
      if ($carrier -eq 'MIS_URUMQI_EPH0') { $dpTgt = $sUr.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) }
      elseif ($carrier -eq 'MIS_HONOLULU_EPH0') { $dpTgt = $sHo.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) }
      else { $dpTgt = $sCv.sat.DataProviders.Item('Cartesian Position').Group.Item([int]10) }
      $endSec = 900; if ($carrier -eq 'MIS_HONOLULU_EPH0') { $endSec = 1800 } elseif ($carrier -eq 'MIS_COVCTRL') { $endSec = 7200 }
      $secs = New-Object System.Collections.ArrayList
      foreach ($we in $edgeSecs) {
        if ($we.observer -eq $obsName -and $we.carrier -eq $carrier -and $we.stage -eq 0) {
          [void]$secs.Add($we.sec); [void]$secs.Add($we.sec - 1); [void]$secs.Add($we.sec + 1); [void]$secs.Add($we.sec - 30); [void]$secs.Add($we.sec + 30)
        }
      }
      if ($secs.Count -eq 0) { continue }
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
      [void]$posDump.Add(@{ observer=$obsName; carrier=$carrier; rows=$rows.ToArray() })
    }
  }
  ConvertTo-Json -InputObject @{
    purpose = 'STK09 constraint decomposition: stage0=all four constraints disabled, stage1=+Range, stage2=+ElevationAngle, stage3=+AngularRate, stage4=+LOSSunExclusion (original config). The stage where windows vanish identifies the binding constraint. Constraints restored to scenario values afterwards.'
    scenarioSaved = $false
    stages = $stageRows.ToArray()
    runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk09-decomp-summary.json')
  ConvertTo-Json -InputObject @{ note = 'raw J2000 positions (km) at stage0 window edges (+-1s, +-30s) for off-line math validation'; pairs = $posDump.ToArray() } -Depth 6 |
    Set-Content -Encoding UTF8 ($DELIV + '\stk09-decomp-pos.json')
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
