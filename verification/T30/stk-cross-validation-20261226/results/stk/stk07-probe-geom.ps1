# STK07 geometry probe v2: defensive DP enumeration, then read J2000 positions of
# A0176_DCONE and MISSILE_HONOLULU_T500 at the software window samples and compute
# geocentric-radial nadir angle theta = arccos(dot(-r_sat_hat, LOS_hat)).
# Software reports alphaDeg 59.05~59.40 across window 00:33:14~00:36:11 (band [59,79]).
# Scenario loaded unmodified; MISSILE_HONOLULU_T500 re-created from shifted .e; never saved.
$ErrorActionPreference = 'Stop'
$PIA    = 'C:\Program Files\AGI\STK 11\bin\Primary Interop Assemblies'
$DELIV  = 'G:\5-YG\space-ground-visible\verification\T30\stk-cross-validation-20261226\results\stk'
$SCPATH = $DELIV + '\stk-save\scenario-2-ground.sc'
$LOG    = $DELIV + '\stk07-probe-geom.log'
function Log($m) {
  Add-Content -Path $LOG -Value ('[' + (Get-Date).ToString('yyyy-MM-dd HH:mm:ss.fff') + '] ' + $m) -Encoding ASCII
}
function List-DPs($obj, $name) {
  # Defensive: log element count and element names (DataProviders may be a group-style collection).
  $names = @()
  try {
    $n = -1
    try { $n = $obj.DataProviders.Count } catch { }
    if ($n -lt 0) { $n = 0; while ($n -lt 60) { try { [void]$obj.DataProviders.Item([int]$n); $n++ } catch { break } } }
    for ($i = 0; $i -lt $n; $i++) {
      try { $d = $obj.DataProviders.Item([int]$i); $names += ('#' + $i + ':' + $d.Name + '[' + $d.Type + ']') } catch { $names += ('#' + $i + ':ERR') }
    }
  } catch { $names += 'ENUM-ERR ' + $_.Exception.Message }
  Log ('DP-LIST ' + $name + ' : ' + ($names -join ' | '))
  return $names
}
function Get-PosKm($obj, $objName, $epoch) {
  # Try group-style 'Cartesian Position' with a fixed-interval group, then flat-style DP ExecSingle.
  foreach ($dpName in @('Cartesian Position','J2000 Position')) {
    try {
      $dp = $obj.DataProviders.Item($dpName)
    } catch { Log ('DP-MISS ' + $objName + ' ' + $dpName); continue }
    # group-style: build-sc2.ps1 proved $dp.Group.Item(10).ExecSingle(...) works via COM dynamic dispatch
    try {
      $gn = -1
      try { $gn = $dp.Group.Count } catch { }
      if ($gn -lt 0) { $gn = 0; while ($gn -lt 20) { try { [void]$dp.Group.Item([int]$gn); $gn++ } catch { break } } }
      $gs = @()
      for ($i = 0; $i -lt $gn; $i++) { try { $gs += ('#' + $i + '=' + $dp.Group.Item([int]$i).Name) } catch { } }
      Log ('DP-GROUPS ' + $objName + ' ' + $dpName + ' : ' + ($gs -join ' | '))
      # groups are coordinate frames: #10 = J2000 (build-sc2.ps1 precedent)
      foreach ($gi in @(10)) {
        try {
          $g = $dp.Group.Item([int]$gi)
          $r = $g.ExecSingle($epoch)
          $rc = -1
          try { $rc = $r.DataSets.Count } catch { }
          Log ('EXEC ' + $objName + ' ' + $dpName + ' gi=' + $gi + ' DataSets=' + $rc)
          if ($rc -gt 0) {
            $row = $r.DataSets.GetRow(0)
            return @{ x = [double]$row[1]; y = [double]$row[2]; z = [double]$row[3]; src = ($dpName + ' g' + $gi) }
          }
        } catch { Log ('EXEC-ERR ' + $objName + ' ' + $dpName + ' gi=' + $gi + ' : ' + $_.Exception.Message) }
      }
    } catch { Log ('GRP-ERR ' + $objName + ' ' + $dpName + ' : ' + $_.Exception.Message) }
    # flat-style
    try {
      $r = $dp.ExecSingle($epoch)
      $row = $r.DataSets.GetRow(0)
      Log ('EXEC-FLAT ' + $objName + ' ' + $dpName + ' ok')
      return @{ x = [double]$row[1]; y = [double]$row[2]; z = [double]$row[3]; src = ($dpName + ' flat') }
    } catch { Log ('EXEC-FLAT-ERR ' + $objName + ' ' + $dpName + ' : ' + $_.Exception.Message) }
  }
  return $null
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
  $mis = $sc.Children.New(13, 'MISSILE_HONOLULU_T500')
  $mis.SetTrajectoryType(6)
  $mt = [System.Runtime.InteropServices.Marshal]::GetTypedObjectForIUnknown([System.Runtime.InteropServices.Marshal]::GetIUnknownForObject($mis.Trajectory), $asmObj.GetType('AGI.STKObjects._IAgVePropagatorStkExternal'))
  $mt.Filename = $DELIV + '\missile-honolulu-t500.e'
  $mt.Propagate()
  Log 'MIS-OK T500'
  $sat = $sc.Children.Item('A0176_DCONE')
  [void](List-DPs $sat 'A0176_DCONE')
  [void](List-DPs $mis 'MISSILE_HONOLULU_T500')
  $samples = @('00:33:10','00:33:14','00:33:20','00:34:00','00:34:32','00:35:30','00:36:05','00:36:11','00:36:15')
  $rows = New-Object System.Collections.ArrayList
  foreach ($t in $samples) {
    $epoch = '22 Dec 2026 ' + $t + '.000'
    $ps = Get-PosKm $sat 'A0176_DCONE' $epoch
    $pm = Get-PosKm $mis 'MISSILE_HONOLULU_T500' $epoch
    if ($null -eq $ps -or $null -eq $pm) { Log ('SKIP ' + $t + ' pos missing'); continue }
    $sx=$ps.x; $sy=$ps.y; $sz=$ps.z
    $losx=$pm.x-$sx; $losy=$pm.y-$sy; $losz=$pm.z-$sz
    $snorm=[Math]::Sqrt($sx*$sx+$sy*$sy+$sz*$sz)
    $lnorm=[Math]::Sqrt($losx*$losx+$losy*$losy+$losz*$losz)
    $cosT = (-$sx*$losx - $sy*$losy - $sz*$losz) / ($snorm*$lnorm)
    $thetaDeg = [Math]::Acos([Math]::Min(1.0,[Math]::Max(-1.0,$cosT)))*180.0/[Math]::PI
    $row = @{ time = $t; rangeKm = [Math]::Round($lnorm,3); nadirAngleDeg = [Math]::Round($thetaDeg,4); elevRadialDeg = [Math]::Round(90.0-$thetaDeg,4); satSrc = $ps.src; mslSrc = $pm.src }
    [void]$rows.Add($row)
    Log ('GEOM ' + $t + ' rangeKm=' + $row.rangeKm + ' nadir=' + $row.nadirAngleDeg + ' elevRadial=' + $row.elevRadialDeg + ' src=' + $ps.src + '/' + $pm.src)
  }
  ConvertTo-Json -InputObject @{ pair='A0176_DCONE x MISSILE_HONOLULU_T500'; band='theta [59,79] deg (software alphaDeg); STK constraint ElevationAngle [11,31] geodetic horizon'; note='theta = arccos(dot(-r_sat_hat, LOS_hat)) geocentric radial; STK Access returned 0 windows; software window alphaDeg 59.05~59.40'; samples = $rows.ToArray(); computedUtc = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') } -Depth 6 | Set-Content -Encoding UTF8 ($DELIV + '\stk07-geom-probe.json')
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
