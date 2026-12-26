# STK07 v7 diagnostic: identify what the propagator object REALLY is after SetPropagatorType(6).
# - read back satellite PropagatorType
# - dump $prop | Get-Member (real COM dispatch list) to the log
# - retry StartTime with [datetime]
# - same procedure with the STK training ephemeris (Covariance_Example.e, epoch 2006) as format control
# - save both probe satellites as .sat object files and log the propagator section
$ErrorActionPreference = 'Stop'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-diag-prop.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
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
$before = @(Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id)
Log ('PRE-STK-PIDS ' + ($before -join ','))
$app = $null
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
  # --- probe 1: our .e ---
  $s1 = $sc.Children.New(18, 'PROBE_V7A')
  $s1.SetPropagatorType(6)
  try { Log ('PTYPE-READBACK ' + $s1.PropagatorType) } catch { Log ('PTYPE-READBACK-ERR: ' + $_.Exception.Message) }
  try { Log ('PTYPE-SUPPORTED 6? ' + $s1.IsPropagatorTypeSupported(6)) } catch { Log ('PTYPE-SUPPORTED-ERR: ' + $_.Exception.Message) }
  $p1 = $s1.Propagator
  Log ('P1 powershell type: ' + $p1.GetType().FullName)
  $gm = ($p1 | Get-Member | ForEach-Object { $_.Name }) -join ','
  Log ('P1 MEMBERS: ' + $gm)
  $p1.Filename = $DELIV + '\missile-honolulu.e'
  Log ('P1 filename readback: ' + $p1.Filename)
  try { $p1.StartTime = [datetime]'2026-12-22T00:00:00'; Log ('P1 StartTime(datetime) ok: ' + $p1.StartTime) } catch { Log ('P1 StartTime(datetime) ERR: ' + $_.Exception.Message) }
  try { $p1.Override = $true; Log 'P1 Override ok' } catch { Log ('P1 Override ERR: ' + $_.Exception.Message) }
  try { $p1.Propagate(); Log 'P1 propagate-ok' } catch { Log ('P1 propagate ERR: ' + $_.Exception.Message) }
  [void](Try-Pos $s1 'PROBE_V7A' '22 Dec 2026 00:00:00.000')
  try { $s1.SaveObjectFile($DELIV + '\probe-v7a.sat'); Log 'SAVE-A ok' } catch { Log ('SAVE-A ERR: ' + $_.Exception.Message) }
  # --- probe 2: official training ephemeris (format control) ---
  $s2 = $sc.Children.New(18, 'PROBE_V7B')
  $s2.SetPropagatorType(6)
  $p2 = $s2.Propagator
  $p2.Filename = 'C:\Program Files\AGI\STK 11\Help\stktraining\text\Covariance_Example.e'
  Log ('P2 filename readback: ' + $p2.Filename)
  try { $p2.Propagate(); Log 'P2 propagate-ok' } catch { Log ('P2 propagate ERR: ' + $_.Exception.Message) }
  [void](Try-Pos $s2 'PROBE_V7B' '01 Jul 2006 12:00:00.000')
  try { $s2.SaveObjectFile($DELIV + '\probe-v7b.sat'); Log 'SAVE-B ok' } catch { Log ('SAVE-B ERR: ' + $_.Exception.Message) }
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
