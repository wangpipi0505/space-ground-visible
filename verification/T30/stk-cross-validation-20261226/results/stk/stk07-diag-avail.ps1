# STK07 diagnostic: why does MISSILE_HONOLULU_T500 return empty DP rows while
# MISSILE_HONOLULU (offset 0) had data in STK03 build sanity?
# - sample J2000 positions of both missiles at several instants
# - read each object's available-interval DP ('Interval'/'Available Times')
# - log trajectory propagator type/time period settings
# Scenario loaded unmodified; never saved.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-diag-avail.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
function Try-Pos($obj, $objName, $epoch) {
  try {
    $dp = $obj.DataProviders.Item('Cartesian Position')
    $g = $dp.Group.Item([int]10)
    $r = $g.ExecSingle($epoch)
    $rc = -1
    try { $rc = $r.DataSets.Count } catch { }
    if ($rc -gt 0) {
      $row = $r.DataSets.GetRow(0)
      Log ('POS-OK ' + $objName + ' ' + $epoch + ' J2000 x=' + $row[1] + ' y=' + $row[2] + ' z=' + $row[3])
    } else {
      Log ('POS-EMPTY ' + $objName + ' ' + $epoch + ' DataSets=' + $rc)
    }
  } catch { Log ('POS-ERR ' + $objName + ' ' + $epoch + ' : ' + $_.Exception.Message) }
}
function Try-Avail($obj, $objName) {
  foreach ($dpName in @('Available Times','Interval','Interval List')) {
    try {
      $dp = $obj.DataProviders.Item($dpName)
      $r = $null
      try {
        $g = $dp.Group.Item([int]10)
        $r = $g.Exec()
      } catch {
        $r = $dp.Exec()
      }
      if ($null -ne $r) {
        $n = -1
        try { $n = $r.DataSets.Count } catch { }
        Log ('AVAIL ' + $objName + ' ' + $dpName + ' DataSets=' + $n)
        if ($n -gt 0) {
          $row = $r.DataSets.GetRow(0)
          $vals = @()
          for ($i = 0; $i -lt $row.Length; $i++) { $vals += ('c' + $i + '=' + $row[$i]) }
          Log ('AVAIL-ROW ' + $objName + ' ' + $dpName + ' : ' + ($vals -join ' '))
        }
      }
    } catch { Log ('AVAIL-ERR ' + $objName + ' ' + $dpName + ' : ' + $_.Exception.Message) }
  }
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
  $mis0 = $sc.Children.Item('MISSILE_HONOLULU')
  # offset-0 baseline samples
  foreach ($t in @('00:00:00','00:10:00','00:20:00','00:29:00')) {
    Try-Pos $mis0 ('MIS0') ('22 Dec 2026 ' + $t + '.000')
  }
  Try-Avail $mis0 'MIS0'
  # T500: re-create identically to stk07-run-t500.ps1
  $mis = $sc.Children.New(13, 'MISSILE_HONOLULU_T500')
  $mis.SetTrajectoryType(6)
  $mt = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
  $mt.Filename = $DELIV + '\missile-honolulu-t500.e'
  Log ('FILENAME-READBACK ' + $mt.Filename)
  $mt.Propagate()
  Log 'PROPAGATE-OK'
  foreach ($t in @('00:08:20','00:10:00','00:20:00','00:30:00','00:33:20','00:38:00','00:40:00')) {
    Try-Pos $mis ('T500') ('22 Dec 2026 ' + $t + '.000')
  }
  Try-Avail $mis 'T500'
  # trajectory object introspection via ExecuteCommand (Connect)
  try {
    $cmd = $root.ExecuteCommand('GetVoice / *')
  } catch { }
  try {
    $out = $root.ExecuteCommand('ReportCreate */Missile/MISSILE_HONOLULU_T500 Type Plain Style "Cartesian Position" Time "22 Dec 2026 00:33:20.000" CoordJ2000')
    Log ('CONNECT-REPORT first lines:')
    $lines = $out -split "`n"
    foreach ($l in ($lines | Select-Object -First 6)) { Log ('CONNECT> ' + $l.Trim()) }
  } catch { Log ('CONNECT-ERR : ' + $_.Exception.Message) }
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
