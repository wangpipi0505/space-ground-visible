# STK04 (2026-12-26): load STK03 saved scenario-1-space.sc and compute/export Access intervals.
# 72 pairs: A2_unified 50 (5 obs x 10 targets) + A1_catalog 10 (OB_B_A1 x 10 targets) + C_downlink 12 (3 sats x 4 facilities).
# C-path semantics: software downlink plan (3) uses ONLY station elevation constraints, so the observer
# satellites' A2 payload constraints (Range/ElevAngle/AngularRate/LOSSunExclusion) are REMOVED in-session
# before computing the 12 C pairs (removal proven by probe stk04-probe-constraints: 7->5->7 windows).
# The scenario is NEVER saved -> on-disk STK03 bundle stays untouched.
# Launch discipline (STK02/STK03 lessons): Visible=$true, wait 8s, object model only, no Connect SetState.
# NOTE: Log() writes to file ONLY (Write-Output inside Export-Pair would pollute its return value).
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-1-space.sc'
$LOG    = $DELIV + '\stk04-run-sc1.log'
$ExpectedChildren = 20
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
$CSTR_A2 = 'Range Min 500 / Max 12000 km; ElevationAngle Min -60 / Max 60 deg; AngularRate Max 0.3 deg/s (EnableMin=false); LOSSunExclusion 30 deg'
$CSTR_A1 = 'Range Min 1000 / Max 4000 km; ElevationAngle Min -4 / Max 60 deg; AngularRate Max 0.3 deg/s (EnableMin=false); LOSSunExclusion 90 deg'
$CSTR_C  = 'Facility ElevationAngle Min 5 / Max 90 deg ONLY (observer-satellite A2 constraints removed in-session for C path; scenario not saved)'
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
function Count-CstrItems($obj) {
  $ac = $obj.AccessConstraints
  $n = -1
  try { $n = $ac.Count } catch { }
  if ($n -lt 0) { $n = 0; while ($n -lt 20) { try { [void]$ac.Item([int]$n); $n++ } catch { break } } }
  return $n
}
function Parse-StkEpoch($s) {
  try { return [datetime]::ParseExact($s, 'dd MMM yyyy HH:mm:ss.fff', [System.Globalization.CultureInfo]::InvariantCulture) }
  catch { return $null }
}
function Export-Pair($sc, $grp, $obsName, $tgtName, $cstrText) {
  $res = @{ ok = $false; group = $grp; windows = -1; computeMs = -1; totalSec = $null; firstStart = ''; firstEnd = ''; error = '' }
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
    [void]$sb.AppendLine('ScenarioFile : stk-save/scenario-1-space.sc')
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
  foreach ($nm in @('OB_B_A2','OB_A_A2','CZ8A_RB_A2','OB_H_A2','OB_G_A2','OB_B_A1',
                    'TGT_ELECTRON_KICK_STAGE_R_B_2','TGT_CARBSAR_2397','TGT_ONEWEB_0552_10539')) {
    $r = Get-CstrReadback ($sc.Children.Item($nm))
    Log ('CSTR-READBACK ' + $nm + ' : ' + $r)
    [void]$rb.Add(@{ object = $nm; constraints = $r })
  }
  foreach ($nm in @('ST_KASHI','ST_TAIYUAN','ST_XIAN','ST_SANYA')) {
    $r = Get-CstrReadback ($sc.Children.Item($nm))
    Log ('CSTR-READBACK ' + $nm + ' : ' + $r)
    [void]$rb.Add(@{ object = $nm; constraints = $r })
  }
  $evidence.constraintsReadback = $rb.ToArray()
  # --- sanity pairs first (vs STK03 smoke stk-access-smoke-sc1.json) ---
  $sanity = @(
    @('A2','CZ8A_RB_A2','TGT_CARBSAR_2397',50,$CSTR_A2),
    @('A2','OB_B_A2','TGT_ONEWEB_0552_10539',37,$CSTR_A2),
    @('A1','OB_B_A1','TGT_SOYUZ_MS_29_151',0,$CSTR_A1)
  )
  $sanityOk = $true
  foreach ($p in $sanity) {
    $r = Export-Pair $sc $p[0] $p[1] $p[2] $p[4]
    if ($p[0] -eq 'A2') { $r.group = 'A2_unified' } else { $r.group = 'A1_catalog' }
    [void]$summary.Add($r)
    if (-not $r.ok -or $r.windows -ne $p[3]) { $sanityOk = $false; Log ('SANITY-MISMATCH ' + $p[1] + ' x ' + $p[2] + ' expected=' + $p[3] + ' got=' + $r.windows + ' ok=' + $r.ok) }
    else { Log ('SANITY-MATCH ' + $p[1] + ' x ' + $p[2] + ' windows=' + $p[3]) }
  }
  if (-not $sanityOk) {
    # fallback: re-propagate all satellites (loaded ephemeris refresh), recompute sanity pairs
    Log 'FALLBACK: re-propagating all satellites after load'
    foreach ($nm in @('OB_B_A2','OB_A_A2','CZ8A_RB_A2','OB_H_A2','OB_G_A2','OB_B_A1',
                      'TGT_ELECTRON_KICK_STAGE_R_B_2','TGT_SOYUZ_MS_29_151','TGT_COSMOS_2609_1209','TGT_SL_4_R_B_1210',
                      'TGT_CARBSAR_2397','TGT_COSMOS_970_DEB_4436','TGT_COSMOS_970_DEB_4447','TGT_AAC_AIS_SAT3_8639',
                      'TGT_AAC_HSI_SAT2_10019','TGT_ONEWEB_0552_10539')) {
      try { $sc.Children.Item($nm).Propagator.Propagate(); Log ('REPROP-OK ' + $nm) }
      catch { Log ('REPROP-FAIL ' + $nm + ' : ' + $_.Exception.Message) }
    }
    $sanityOk = $true
    $summary.Clear()   # drop first-round sanity entries; only those 3 were added so far
    foreach ($p in $sanity) {
      $r = Export-Pair $sc $p[0] $p[1] $p[2] $p[4]
      if ($p[0] -eq 'A2') { $r.group = 'A2_unified' } else { $r.group = 'A1_catalog' }
      [void]$summary.Add($r)
      if (-not $r.ok -or $r.windows -ne $p[3]) { $sanityOk = $false; Log ('SANITY-MISMATCH-AFTER-REPROP ' + $p[1] + ' x ' + $p[2] + ' expected=' + $p[3] + ' got=' + $r.windows) }
    }
    if (-not $sanityOk) { Log 'ABORT: sanity mismatch persists after re-propagation'; $app.Quit(); exit 4 }
  }
  # --- A2 remaining 48 pairs (sanity 2 A2 pairs already computed) ---
  $a2obs = @('OB_B_A2','OB_A_A2','CZ8A_RB_A2','OB_H_A2','OB_G_A2')
  $targets = @('TGT_ELECTRON_KICK_STAGE_R_B_2','TGT_SOYUZ_MS_29_151','TGT_COSMOS_2609_1209','TGT_SL_4_R_B_1210',
               'TGT_CARBSAR_2397','TGT_COSMOS_970_DEB_4436','TGT_COSMOS_970_DEB_4447','TGT_AAC_AIS_SAT3_8639',
               'TGT_AAC_HSI_SAT2_10019','TGT_ONEWEB_0552_10539')
  foreach ($o in $a2obs) {
    foreach ($t in $targets) {
      if (($o -eq 'CZ8A_RB_A2' -and $t -eq 'TGT_CARBSAR_2397') -or ($o -eq 'OB_B_A2' -and $t -eq 'TGT_ONEWEB_0552_10539')) { continue }
      $r = Export-Pair $sc 'A2' $o $t $CSTR_A2
      $r.group = 'A2_unified'
      [void]$summary.Add($r)
    }
  }
  # --- A1 remaining 9 pairs (sanity pair already computed) ---
  foreach ($t in $targets) {
    if ($t -eq 'TGT_SOYUZ_MS_29_151') { continue }
    $r = Export-Pair $sc 'A1' 'OB_B_A1' $t $CSTR_A1
    $r.group = 'A1_catalog'
    [void]$summary.Add($r)
  }
  # --- C path: remove observer-satellite constraints in-session (NOT saved), then compute 12 pairs ---
  # Probe evidence (stk04-probe-constraints.log): with A2 constraints OB_B_A2xST_KASHI=7 windows,
  # after RemoveConstraint(34/14/3/29) = 5, after re-add = 7 -> removal is real and restorable.
  $cSats = @('CZ8A_RB_A2','OB_B_A2','OB_H_A2')
  $surg = New-Object System.Collections.ArrayList
  $removalOk = $true
  foreach ($nm in $cSats) {
    $sat = $sc.Children.Item($nm)
    $beforeTxt = Get-CstrReadback $sat
    $nBefore = Count-CstrItems $sat
    $removed = @(); $failed = @()
    foreach ($t in 34,14,3,29) {
      try { $sat.AccessConstraints.RemoveConstraint([int]$t); $removed += $t }
      catch { $failed += $t; Log ('CSTR-REMOVE-FAIL ' + $nm + ' type=' + $t + ' : ' + $_.Exception.Message) }
    }
    $nAfter = Count-CstrItems $sat
    $afterTxt = Get-CstrReadback $sat
    Log ('CSTR-SURGERY ' + $nm + ' removed=[' + ($removed -join ',') + '] failed=[' + ($failed -join ',') + '] items ' + $nBefore + '->' + $nAfter)
    Log ('CSTR-SURGERY-READBACK ' + $nm + ' before: ' + $beforeTxt)
    Log ('CSTR-SURGERY-READBACK ' + $nm + ' after : ' + $afterTxt)
    [void]$surg.Add(@{ object = $nm; removedTypes = $removed; failedTypes = $failed; itemCountBefore = $nBefore; itemCountAfter = $nAfter; before = $beforeTxt; after = $afterTxt })
    # LineOfSight item always remains: 5 items (LOS+4) -> 1; if count did not drop, removal failed
    if ($nAfter -ge $nBefore) { $removalOk = $false; Log ('CSTR-REMOVAL-NOT-CONFIRMED ' + $nm) }
  }
  $evidence.cSurgery = $surg.ToArray()
  if (-not $removalOk) {
    Log 'ABORT: C-path constraint removal not confirmed - refusing to export C pairs with wrong constraint state'
    $evidence.cPairsComputed = $false
    ConvertTo-Json -InputObject $evidence -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk04-constraints-sc1.json')
    $app.Quit(); exit 6
  }
  $evidence.cPairsComputed = $true
  $facs = @('ST_KASHI','ST_TAIYUAN','ST_XIAN','ST_SANYA')
  foreach ($o in $cSats) {
    foreach ($f in $facs) {
      $r = Export-Pair $sc 'C' $o $f $CSTR_C
      $r.group = 'C_downlink'
      [void]$summary.Add($r)
    }
  }
  # --- summary artifacts (scenario NEVER saved) ---
  $evidence.scenarioSaved = $false
  $evidence.loadedFrom = 'stk-save/scenario-1-space.sc'
  $evidence.runCompletedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')
  $okCount = 0; $winSum = 0
  foreach ($r in $summary) { if ($r.ok) { $okCount++; $winSum += $r.windows } }
  $evidence.pairsTotal = $summary.Count
  $evidence.pairsOk = $okCount
  $evidence.windowsTotal = $winSum
  ConvertTo-Json -InputObject @{ results = $summary.ToArray() } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk04-access-summary-sc1.json')
  ConvertTo-Json -InputObject $evidence -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk04-constraints-sc1.json')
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
