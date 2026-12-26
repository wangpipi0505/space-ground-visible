# STK07 decisive probe: does the missile object actually feed data into Access?
# - BARE_SAT_A0176: new satellite, same A0176 classical elements, NO access constraints
# - unconstrained Access BARE x MISSILE_HONOLULU(offset0, covers 00:00~00:30) and
#   BARE x MISSILE_HONOLULU_T500 (covers 00:08:20~00:38:20)
#   => if windows>0 the missiles carry data and the DCONE 0-window is a constraint verdict;
#      if windows==0 for BOTH the missile objects carry no data at all.
# - then re-propagate both missiles explicitly and re-read DP J2000 at two instants.
# - finally re-run A0176_DCONE x MISSILE_HONOLULU_T500 constrained Access as control.
# Scenario loaded unmodified; never saved.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-probe-bare.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
function Access-Windows($obs, $obsName, $tgt, $tgtName) {
  try {
    $a = $obs.GetAccessToObject($tgt)
    $a.ComputeAccess()
    $n = $a.ComputedAccessIntervalTimes.Count
    $ivs = @()
    if ($n -gt 0) {
      $arr = $a.ComputedAccessIntervalTimes.ToArray([int]0, [int]$n)
      for ($i = 0; $i -lt $n; $i++) { $ivs += ('  ' + $arr[$i,0] + ' -> ' + $arr[$i,1]) }
    }
    Log ('ACCESS-OK ' + $obsName + ' x ' + $tgtName + ' windows=' + $n)
    foreach ($iv in $ivs) { Log ('ACCESS-IV ' + $obsName + ' x ' + $tgtName + $iv) }
    return $n
  } catch { Log ('ACCESS-ERR ' + $obsName + ' x ' + $tgtName + ' : ' + $_.Exception.Message); return -1 }
}
function Try-Pos($obj, $objName, $epoch) {
  try {
    $dp = $obj.DataProviders.Item('Cartesian Position')
    $r = $dp.Group.Item([int]10).ExecSingle($epoch)
    $rc = -1
    try { $rc = $r.DataSets.Count } catch { }
    if ($rc -gt 0) {
      $row = $r.DataSets.GetRow(0)
      Log ('POS-OK ' + $objName + ' ' + $epoch + ' x=' + $row[1] + ' y=' + $row[2] + ' z=' + $row[3])
    } else {
      Log ('POS-EMPTY ' + $objName + ' ' + $epoch + ' DataSets=' + $rc)
    }
  } catch { Log ('POS-ERR ' + $objName + ' ' + $epoch + ' : ' + $_.Exception.Message) }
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
  # 1) bare observer satellite, A0176 elements, no constraints
  $sat = $sc.Children.New(18, 'BARE_SAT_A0176')
  $prop = $sat.Propagator
  $rep = $prop.InitialState.Representation
  $rep.Epoch = '21 Dec 2026 22:54:58.137984'
  $cls = $rep.ConvertTo(1)
  $cls.CoordinateSystemType = 3
  $cls.SizeShapeType = 4
  $cls.SizeShape.SemiMajorAxis = 7532.00905282779
  $cls.SizeShape.Eccentricity = 0.0006635
  $cls.Orientation.Inclination = 64.79
  $cls.Orientation.ArgOfPerigee = 309.0903
  $cls.Orientation.AscNodeType = 1
  $cls.Orientation.AscNode.Value = 292.3853
  $cls.LocationType = 2
  $cls.Location.Value = 50.9536
  $rep.Assign($cls)
  $prop.UseScenarioAnalysisTime = $true
  $prop.Step = 60.0
  $prop.Propagate()
  Log 'BARE-OK'
  # 2) missiles
  $mis0 = $sc.Children.Item('MISSILE_HONOLULU')
  $mis = $sc.Children.New(13, 'MISSILE_HONOLULU_T500')
  $mis.SetTrajectoryType(6)
  $mt = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
  $mt.Filename = $DELIV + '\missile-honolulu-t500.e'
  $mt.Propagate()
  Log 'T500-PROP-OK'
  # 3) unconstrained accesses BEFORE any explicit re-propagation of mis0
  [void](Access-Windows $sat 'BARE' $mis0 'MIS0_as-loaded')
  [void](Access-Windows $sat 'BARE' $mis 'T500_propagated')
  # 4) explicit re-propagation of both missiles, then DP reads
  try { $mis0.Trajectory.Propagate(); Log 'MIS0-REPROP-OK' } catch { Log ('MIS0-REPROP-ERR : ' + $_.Exception.Message) }
  Try-Pos $mis0 'MIS0' '22 Dec 2026 00:00:00.000'
  Try-Pos $mis 'T500' '22 Dec 2026 00:33:20.000'
  # 5) unconstrained accesses again after re-propagation
  [void](Access-Windows $sat 'BARE' $mis0 'MIS0_reprop')
  [void](Access-Windows $sat 'BARE' $mis 'T500_reprop')
  # 6) control: constrained pair
  $dcone = $sc.Children.Item('A0176_DCONE')
  [void](Access-Windows $dcone 'A0176_DCONE' $mis 'T500_constrained')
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
