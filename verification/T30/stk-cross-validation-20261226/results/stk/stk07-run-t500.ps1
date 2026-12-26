# STK07 (2026-12-27): offset-dimension cross check for D-group.
# Load stk-save/scenario-2-ground.sc (unchanged), create MISSILE_HONOLULU_T500 from
# the +500s shifted ephemeris missile-honolulu-t500.e (launch 00:08:20), then compute
# A0176_DCONE x MISSILE_HONOLULU_T500 Access and export STK07_DCONE_T500.txt.
# Side evidences: DSAT_DCONE / A0174_DCONE x T500 (software reports 0 windows there)
# and A0176_DCONE x MISSILE_HONOLULU (offset 0, expected 0 = STK04 baseline sanity).
# Scenario is NEVER saved. Launch discipline: Visible=$true, wait 8s, object model only.
# NOTE: Log() writes to file ONLY.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-run-t500.log'
$ExpectedChildren = 17
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
$CSTR_DCONE = 'ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited'
function Parse-StkEpoch($s) {
  try { return [datetime]::ParseExact($s, 'dd MMM yyyy HH:mm:ss.fff', [System.Globalization.CultureInfo]::InvariantCulture) }
  catch { return $null }
}
function Export-Pair($sc, $grp, $obsName, $tgtName, $cstrText, $tag) {
  $res = @{ ok = $false; windows = -1; computeMs = -1; totalSec = $null; firstStart = ''; firstEnd = ''; error = '' }
  $sw = [System.Diagnostics.Stopwatch]::StartNew()
  try {
    $obs = $sc.Children.Item($obsName)
    $tgt = $sc.Children.Item($tgtName)
  } catch {
    $res.error = 'OBJECT-MISSING: ' + $_.Exception.Message
    return $res
  }
  try {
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
    $fname = 'STK07_' + $tag + '.txt'
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.AppendLine('STK07 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
    [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc (loaded unmodified, never saved)')
    [void]$sb.AppendLine('Group        : ' + $grp)
    [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
    [void]$sb.AppendLine('TargetEphem  : missile-honolulu-t500.e (ScenarioEpoch shifted +500s -> 22 Dec 2026 00:08:20.000000; data rows identical to missile-honolulu.e; coverage 00:08:20~00:38:20 UTC)')
    [void]$sb.AppendLine('Constraints  : ' + $cstrText)
    [void]$sb.AppendLine('ComputedUtc  : ' + (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))
    [void]$sb.AppendLine('ComputeMs    : ' + $res.computeMs)
    [void]$sb.AppendLine('Windows      : ' + $n)
    if ($null -ne $res.totalSec) { [void]$sb.AppendLine('TotalSec     : ' + $res.totalSec) } else { [void]$sb.AppendLine('TotalSec     : n/a (epoch parse failed, raw intervals below are authoritative)') }
    $idx = 1
    foreach ($iv in $ivs) {
      $s = Parse-StkEpoch $iv[0]; $e = Parse-StkEpoch $iv[1]
      $dur = ''
      if ($null -ne $s -and $null -ne $e) { $dur = [Math]::Round(($e - $s).TotalSeconds, 3).ToString() + 's' }
      [void]$sb.AppendLine('  ' + $idx.ToString('000') + '  ' + $iv[0] + ' -> ' + $iv[1] + '  ' + $dur)
      $idx++
    }
    if ($tag -ne '') { Set-Content -Path ($DELIV + '\' + $fname) -Value $sb.ToString() -Encoding ASCII; $res.outFile = $fname }
    Log ('PAIR-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' computeMs=' + $res.computeMs + ' totalSec=' + $res.totalSec + ' file=' + $fname)
  } catch {
    $sw.Stop()
    $res.error = $_.Exception.Message
    Log ('ACCESS-FAIL ' + $obsName + ' x ' + $tgtName + ' : ' + $res.error)
  }
  return $res
}
$summary = New-Object System.Collections.ArrayList
$evidence = @{}
$exitCode = 0
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
if ($before.Count -gt 0) { Log 'WARN: pre-existing STK processes - not owned by this session, will not be killed' }
try {
  $asmObj = [Reflection.Assembly]::LoadFrom("$PIA\AGI.STKObjects.Interop.dll")
  $app = $null; $launched = $false
  foreach ($attempt in 1..3) {
    try {
      $app = New-Object -ComObject STK11.Application
      $app.Visible = $true
      Start-Sleep -Seconds 8
      $root = $app.Personality2
      Log ('LAUNCH-OK attempt=' + $attempt)
      $launched = $true
      break
    } catch { Log ('LAUNCH-FAIL attempt=' + $attempt + ' : ' + $_.Exception.Message); Start-Sleep -Seconds 5 }
  }
  if (-not $launched) { Log 'ABORT: STK COM launch failed x3'; exit 2 }
  try {
    $root.CloseScenario(); Start-Sleep -Seconds 1; Log 'CLOSE-EXISTING-SCENARIO-OK'
  } catch { Log 'NO-EXISTING-SCENARIO' }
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
  # --- sanity: offset-0 pair must stay 0 windows (STK04 baseline) ---
  $r0 = Export-Pair $sc 'D_ringCone' 'A0176_DCONE' 'MISSILE_HONOLULU' $CSTR_DCONE ''
  $r0.pair = 'A0176_DCONE x MISSILE_HONOLULU (offset 0, baseline sanity)'
  [void]$summary.Add($r0)
  if (-not $r0.ok -or $r0.windows -ne 0) {
    Log ('ABORT: offset-0 sanity expected 0 windows, got ' + $r0.windows + ' ok=' + $r0.ok + ' err=' + $r0.error)
    $app.Quit(); exit 4
  }
  Log 'SANITY-MATCH offset0 windows=0'
  # --- create T+500 missile from shifted ephemeris ---
  $mfile = $DELIV + '\missile-honolulu-t500.e'
  $mis = $sc.Children.New(13, 'MISSILE_HONOLULU_T500')   # 13 = eMissile
  $mis.SetTrajectoryType(6)                              # 6 = ePropagatorStkExternal
  $mt = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
  $mt.Filename = $mfile
  Log ('FILENAME-READBACK MISSILE_HONOLULU_T500: ' + $mt.Filename)
  $mt.Propagate()
  Log 'MIS-OK MISSILE_HONOLULU_T500'
  # --- main pair + side evidences ---
  $r1 = Export-Pair $sc 'D_ringCone' 'A0176_DCONE' 'MISSILE_HONOLULU_T500' $CSTR_DCONE 'DCONE_T500'
  $r1.pair = 'A0176_DCONE x MISSILE_HONOLULU_T500'
  [void]$summary.Add($r1)
  foreach ($o in @('DSAT_DCONE','A0174_DCONE')) {
    $r = Export-Pair $sc 'D_ringCone' $o 'MISSILE_HONOLULU_T500' $CSTR_DCONE ''
    $r.pair = ($o + ' x MISSILE_HONOLULU_T500 (side evidence)')
    [void]$summary.Add($r)
  }
  # --- summary artifacts (scenario NEVER saved) ---
  $evidence.scenarioSaved = $false
  $evidence.loadedFrom = 'stk-save/scenario-2-ground.sc'
  $evidence.newObject = 'MISSILE_HONOLULU_T500 (eMissile, ePropagatorStkExternal, missile-honolulu-t500.e)'
  $evidence.softwareReference = 'results/our/STK07-D-honolulu-t500-resp.json (A0176 T+500 window 00:33:14~00:36:11 177s)'
  $evidence.runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  ConvertTo-Json -InputObject @{ results = $summary.ToArray(); evidence = $evidence } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-t500-summary.json')
  Log ('DONE pairs=' + $summary.Count)
} catch {
  Log ('FATAL: ' + $_.Exception.Message)
  $exitCode = 5
}
if ($null -ne $app) {
  try { $app.Quit(); Log 'APP-QUIT-OK' } catch { Log ('QUIT-FAIL: ' + $_.Exception.Message) }
}
Start-Sleep -Seconds 3
$after = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
$newLeft = @($after | Where-Object { $before -notcontains $_ })
foreach ($p in $newLeft) {
  try { Stop-Process -Id $p -Force; Log ('KILLED-LEFTOVER ' + $p) } catch { Log ('KILL-FAIL ' + $p + ' : ' + $_.Exception.Message) }
}
$still = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('FINAL-STK-PIDS(mine-left) ' + (@($still | Where-Object { $before -notcontains $_ }) -join ','))
if ($exitCode -ne 0) { exit $exitCode }
