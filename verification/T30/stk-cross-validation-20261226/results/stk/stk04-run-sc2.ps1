# STK04 (2026-12-26): load STK03 saved scenario-2-ground.sc and compute/export Access intervals.
# 18 pairs: B_missile 6 (3 BSPACE obs x 2 missiles) + B_blueStar 3 (3 BSPACE obs x CARBSAR_COPY)
#         + B_groundPoint 3 (3 BGROUND obs x G_URUMQI) + D_ringCone 6 (3 DCONE obs x 2 missiles).
# Constraints are baked into the saved scenario object files (STK03, verified by .sa inspection).
# Scenario is NEVER saved. Launch discipline: Visible=$true, wait 8s, object model only.
# NOTE: Log() writes to file ONLY (Write-Output inside Export-Pair would pollute its return value).
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk04-run-sc2.log'
$ExpectedChildren = 17
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
$CSTR_BSPACE = 'Range Min 500 / Max 12000 km; ElevationAngle Min -60 / Max 60 deg; AngularRate Max 0.3 deg/s (EnableMin=false); LOSSunExclusion 30 deg'
$CSTR_BGPOINT = 'Range Max 2500 km (Min disabled); ElevationAngle Min -85 / Max -10 deg; AngularRate Max 0.5 deg/s (EnableMin=false); LOSSunExclusion 20 deg'
$CSTR_DCONE = 'ElevationAngle Min 11 / Max 31 deg (ring-cone band [59,79] deg from nadir via elev=90-theta); LOSSunExclusion 45 deg; Range unlimited'
function Group-Of($prefix) {
  if ($prefix -eq 'BMISSILE') { return 'B_missile' }
  if ($prefix -eq 'BBLUE') { return 'B_blueStar' }
  if ($prefix -eq 'BGPOINT') { return 'B_groundPoint' }
  if ($prefix -eq 'DCONE') { return 'D_ringCone' }
  return $prefix
}
function Get-CstrReadback($obj) {
  # IAgAccessConstraintCollection.Item(i) is POSITIONAL (probe: type-style index 34 -> out of range).
  # Enumerate positionally; AvailableConstraints (type enum list) logged when readable.
  $ac = $obj.AccessConstraints
  $parts = @()
  try { $parts += ('avail=[' + ($ac.AvailableConstraints -join ',') + ']') } catch { }
  $n = -1
  try { $n = $ac.Count } catch { }
  if ($n -lt 0) { $n = 0; while ($n -lt 20) { try { [void]$ac.Item([int]$n); $n++ } catch { break } } }
  for ($i = 0; $i -lt $n; $i++) {
    try {
      $c = $ac.Item([int]$i)
      $nm = ''
      try { $nm = $c.Name } catch { $nm = '?' }
      $d = @()
      foreach ($p in 'EnableMin','Min','EnableMax','Max','Angle') { try { $d += ($p + '=' + $c.$p) } catch { } }
      $parts += ('item' + $i + '(' + $nm + '): ' + ($d -join ' '))
    } catch { $parts += ('item' + $i + ': ERR ' + $_.Exception.Message) }
  }
  if ($parts.Count -eq 0) { return 'UNREADABLE' }
  return ($parts -join '; ')
}
function Parse-StkEpoch($s) {
  try { return [datetime]::ParseExact($s, 'dd MMM yyyy HH:mm:ss.fff', [System.Globalization.CultureInfo]::InvariantCulture) }
  catch { return $null }
}
function Export-Pair($sc, $grp, $obsName, $tgtName, $cstrText) {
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
    $fname = 'STK04_' + $grp + '_' + $obsName + '__' + $tgtName + '.txt'
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.AppendLine('STK04 Access Interval Export (STK 11 COM object model, ComputedAccessIntervalTimes)')
    [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-2-ground.sc')
    [void]$sb.AppendLine('Group        : ' + $grp)
    [void]$sb.AppendLine('Pair         : ' + $obsName + ' -> ' + $tgtName)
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
    Set-Content -Path ($DELIV + '\' + $fname) -Value $sb.ToString() -Encoding ASCII
    $res.outFile = $fname
    Log ('PAIR-OK ' + $grp + ' ' + $obsName + ' x ' + $tgtName + ' windows=' + $n + ' computeMs=' + $res.computeMs + ' totalSec=' + $res.totalSec + ' file=' + $fname)
  } catch {
    $sw.Stop()
    $res.error = $_.Exception.Message
    Log ('ACCESS-FAIL ' + $grp + ' ' + $obsName + ' x ' + $tgtName + ' : ' + $res.error)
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
  # --- constraint readbacks (evidence: loaded scenario carries STK03 constraints) ---
  $rb = New-Object System.Collections.ArrayList
  foreach ($nm in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE','DSAT_BGROUND','A0176_BGROUND','A0174_BGROUND',
                    'DSAT_DCONE','A0176_DCONE','A0174_DCONE','CARBSAR_COPY','G_URUMQI','MISSILE_URUMQI')) {
    try { $r = Get-CstrReadback ($sc.Children.Item($nm)) }
    catch { $r = 'READBACK-THREW: ' + $_.Exception.Message }
    Log ('CSTR-READBACK ' + $nm + ' : ' + $r)
    [void]$rb.Add(@{ object = $nm; constraints = $r })
  }
  $evidence.constraintsReadback = $rb.ToArray()
  # --- sanity pairs first (vs STK03 smoke stk-access-smoke-sc2.json) ---
  $sanity = @(
    @('DCONE','DSAT_DCONE','MISSILE_URUMQI',0,$CSTR_DCONE),
    @('DCONE','A0176_DCONE','MISSILE_HONOLULU',0,$CSTR_DCONE),
    @('BBLUE','DSAT_BSPACE','CARBSAR_COPY',5,$CSTR_BSPACE),
    @('BGPOINT','A0176_BGROUND','G_URUMQI',0,$CSTR_BGPOINT)
  )
  $sanityOk = $true
  foreach ($p in $sanity) {
    $r = Export-Pair $sc $p[0] $p[1] $p[2] $p[4]
    $r.group = (Group-Of $p[0])
    [void]$summary.Add($r)
    if (-not $r.ok -or $r.windows -ne $p[3]) { $sanityOk = $false; Log ('SANITY-MISMATCH ' + $p[1] + ' x ' + $p[2] + ' expected=' + $p[3] + ' got=' + $r.windows + ' ok=' + $r.ok) }
    else { Log ('SANITY-MATCH ' + $p[1] + ' x ' + $p[2] + ' windows=' + $p[3]) }
  }
  if (-not $sanityOk) {
    Log 'FALLBACK: re-propagating all vehicles after load'
    foreach ($nm in @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE','DSAT_BGROUND','A0176_BGROUND','A0174_BGROUND',
                      'DSAT_DCONE','A0176_DCONE','A0174_DCONE','CARBSAR_COPY')) {
      try { $sc.Children.Item($nm).Propagator.Propagate(); Log ('REPROP-OK ' + $nm) }
      catch { Log ('REPROP-FAIL ' + $nm + ' : ' + $_.Exception.Message) }
    }
    foreach ($nm in @('MISSILE_URUMQI','MISSILE_HONOLULU')) {
      try { $sc.Children.Item($nm).Trajectory.Propagate(); Log ('REPROP-OK ' + $nm) }
      catch { Log ('REPROP-FAIL ' + $nm + ' : ' + $_.Exception.Message) }
    }
    $sanityOk = $true
    $summary.Clear()   # drop first-round sanity entries; only those 4 were added so far
    foreach ($p in $sanity) {
      $r = Export-Pair $sc $p[0] $p[1] $p[2] $p[4]
      $r.group = (Group-Of $p[0])
      [void]$summary.Add($r)
      if (-not $r.ok -or $r.windows -ne $p[3]) { $sanityOk = $false; Log ('SANITY-MISMATCH-AFTER-REPROP ' + $p[1] + ' x ' + $p[2] + ' expected=' + $p[3] + ' got=' + $r.windows) }
    }
    if (-not $sanityOk) { Log 'ABORT: sanity mismatch persists after re-propagation'; $app.Quit(); exit 4 }
  }
  # --- main groups ---
  $bspaceObs = @('DSAT_BSPACE','A0176_BSPACE','A0174_BSPACE')
  $bgroundObs = @('DSAT_BGROUND','A0176_BGROUND','A0174_BGROUND')
  $dconeObs = @('DSAT_DCONE','A0176_DCONE','A0174_DCONE')
  foreach ($o in $bspaceObs) {
    foreach ($t in @('MISSILE_URUMQI','MISSILE_HONOLULU')) {
      $r = Export-Pair $sc 'BMISSILE' $o $t $CSTR_BSPACE
      $r.group = 'B_missile'
      [void]$summary.Add($r)
    }
  }
  foreach ($o in $bspaceObs) {
    if ($o -eq 'DSAT_BSPACE') { continue }   # sanity pair DSAT_BSPACE x CARBSAR_COPY already exported
    $r = Export-Pair $sc 'BBLUE' $o 'CARBSAR_COPY' $CSTR_BSPACE
    $r.group = 'B_blueStar'
    [void]$summary.Add($r)
  }
  foreach ($o in $bgroundObs) {
    if ($o -eq 'A0176_BGROUND') { continue }   # sanity pair already exported
    $r = Export-Pair $sc 'BGPOINT' $o 'G_URUMQI' $CSTR_BGPOINT
    $r.group = 'B_groundPoint'
    [void]$summary.Add($r)
  }
  foreach ($o in $dconeObs) {
    foreach ($t in @('MISSILE_URUMQI','MISSILE_HONOLULU')) {
      if (($o -eq 'DSAT_DCONE' -and $t -eq 'MISSILE_URUMQI') -or ($o -eq 'A0176_DCONE' -and $t -eq 'MISSILE_HONOLULU')) { continue }   # sanity pairs already exported
      $r = Export-Pair $sc 'DCONE' $o $t $CSTR_DCONE
      $r.group = 'D_ringCone'
      [void]$summary.Add($r)
    }
  }
  # --- summary artifacts (scenario NEVER saved) ---
  $evidence.scenarioSaved = $false
  $evidence.loadedFrom = 'stk-save/scenario-2-ground.sc'
  $evidence.runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  $okCount = 0; $winSum = 0
  foreach ($r in $summary) { if ($r.ok) { $okCount++; $winSum += $r.windows } }
  $evidence.pairsTotal = $summary.Count
  $evidence.pairsOk = $okCount
  $evidence.windowsTotal = $winSum
  ConvertTo-Json -InputObject @{ results = $summary.ToArray() } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk04-access-summary-sc2.json')
  ConvertTo-Json -InputObject $evidence -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk04-constraints-sc2.json')
  Log ('DONE pairs=' + $summary.Count + ' ok=' + $okCount + ' windowsTotal=' + $winSum)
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
