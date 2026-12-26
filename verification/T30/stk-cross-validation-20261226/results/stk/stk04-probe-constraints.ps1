# STK04 diagnostic probe (throwaway, no export, scenario NEVER saved):
# 1. how does AccessConstraints.Item(t) behave for types 34/14/3/29
# 2. typed-cast readback via PIA interfaces (proven STK03 Marshal pattern)
# 3. does RemoveConstraint really remove (proof via readback + behavioral window-count change)
# 4. does AddConstraint restore work
$ErrorActionPreference = 'Stop'
$DELIV = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-1-space.sc'
$LOG = $DELIV + '\stk04-probe-constraints.log'
function Log($m) { Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII }
$PIA = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
try {
  $asmObj = [Reflection.Assembly]::LoadFrom("$PIA\AGI.STKObjects.Interop.dll")
  $ifaceNames = $asmObj.GetTypes() | Where-Object { $_.Name -like 'IAgAccessConstraint*' } | Select-Object -ExpandProperty Name
  Log ('PIA-IFACES ' + ($ifaceNames -join ','))
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Start-Sleep -Seconds 8
  $root = $app.Personality2
  try { $root.CloseScenario() } catch { }
  $root.LoadScenario($SCPATH)
  Start-Sleep -Seconds 3
  $sc = $root.CurrentScenario
  Log ('LOADED children=' + $sc.Children.Count)
  $sat = $sc.Children.Item('OB_B_A2')
  $ac = $sat.AccessConstraints
  foreach ($t in 34,14,3,29) {
    try {
      $c = $ac.Item([int]$t)
      $props = @()
      foreach ($p in 'EnableMin','Min','EnableMax','Max','Angle') {
        try { $v = $c.$p; $props += ($p + '=' + $v) } catch { }
      }
      Log ('ITEM t=' + $t + ' OK rawProps: ' + ($props -join ' '))
    } catch { Log ('ITEM t=' + $t + ' THROW: ' + $_.Exception.Message) }
    try { Log ('ISENABLED t=' + $t + ' -> ' + $ac.IsConstraintEnabled([int]$t)) } catch { Log ('ISENABLED t=' + $t + ' THROW: ' + $_.Exception.Message) }
  }
  $pairs = @(,@(34,'IAgAccessConstraintRange'))
  $pairs += ,@(14,'IAgAccessConstraintElevationAngle')
  $pairs += ,@(3,'IAgAccessConstraintAngularRate')
  $pairs += ,@(29,'IAgAccessConstraintLOSSunExclusion')
  foreach ($p in $pairs) {
    $t = $p[0]; $iface = $p[1]
    try {
      $c = $ac.Item([int]$t)
      $typed = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($c), $asmObj.GetType('AGI.STKObjects.' + $iface))
      $props = @()
      foreach ($pr in 'EnableMin','Min','EnableMax','Max','Angle') {
        try { $v = $typed.$pr; $props += ($pr + '=' + $v) } catch { }
      }
      Log ('TYPED t=' + $t + ' ' + $iface + ' props: ' + ($props -join ' '))
      [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject($typed)
    } catch { Log ('TYPED t=' + $t + ' ' + $iface + ' FAIL: ' + $_.Exception.Message) }
  }
  # behavioral test on a C pair: with constraints vs after removal
  $fac = $sc.Children.Item('ST_KASHI')
  $a1 = $sat.GetAccessToObject($fac)
  $a1.ComputeAccess()
  $n1 = $a1.ComputedAccessIntervalTimes.Count
  Log ('C-BEHAVIOR with-A2-constraints OB_B_A2xST_KASHI windows=' + $n1)
  $removed = @(); $failed = @()
  foreach ($t in 34,14,3,29) {
    try { $ac.RemoveConstraint([int]$t); $removed += $t; Log ('REMOVE t=' + $t + ' OK') }
    catch { $failed += $t; Log ('REMOVE t=' + $t + ' FAIL: ' + $_.Exception.Message) }
  }
  foreach ($t in 34,14,3,29) {
    try { $c = $ac.Item([int]$t); Log ('POST-REMOVE ITEM t=' + $t + ' STILL-PRESENT') } catch { Log ('POST-REMOVE ITEM t=' + $t + ' GONE(confirmed by throw)') }
    try { Log ('POST-REMOVE ISENABLED t=' + $t + ' -> ' + $ac.IsConstraintEnabled([int]$t)) } catch { Log ('POST-REMOVE ISENABLED t=' + $t + ' THROW') }
  }
  $a2 = $sat.GetAccessToObject($fac)
  $a2.ComputeAccess()
  $n2 = $a2.ComputedAccessIntervalTimes.Count
  Log ('C-BEHAVIOR after-removal OB_B_A2xST_KASHI windows=' + $n2)
  # restore capability test (probe only, never saved)
  try {
    $rc = $ac.AddConstraint([int]34)
    $rc.EnableMin = $true; $rc.Min = 500.0; $rc.EnableMax = $true; $rc.Max = 12000.0
    $ec = $ac.AddConstraint([int]14)
    $ec.EnableMin = $true; $ec.Min = -60.0; $ec.EnableMax = $true; $ec.Max = 60.0
    $wc = $ac.AddConstraint([int]3)
    $wc.EnableMin = $false; $wc.EnableMax = $true; $wc.Max = 0.3
    $scx = $ac.AddConstraint([int]29)
    $scx.Angle = 30.0
    Log 'RESTORE-ADD OK (all 4 re-added with STK03 values)'
    $a3 = $sat.GetAccessToObject($fac)
    $a3.ComputeAccess()
    $n3 = $a3.ComputedAccessIntervalTimes.Count
    Log ('C-BEHAVIOR after-restore OB_B_A2xST_KASHI windows=' + $n3)
  } catch { Log ('RESTORE-ADD FAIL: ' + $_.Exception.Message) }
} catch {
  Log ('FATAL: ' + $_.Exception.Message)
}
if ($null -ne $app) { try { $app.Quit(); Log 'APP-QUIT-OK' } catch { Log ('QUIT-FAIL: ' + $_.Exception.Message) } }
Start-Sleep -Seconds 3
Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | ForEach-Object { try { Stop-Process -Id $_.Id -Force; Log ('KILLED-LEFTOVER ' + $_.Id) } catch { } }
Log 'PROBE-END'
