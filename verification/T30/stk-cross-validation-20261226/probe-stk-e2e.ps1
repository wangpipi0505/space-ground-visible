# STK probe4: end-to-end engine check via object model + Connect.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Write-Output 'APP-CREATED'
  Start-Sleep -Seconds 10
  $root = $app.Personality2
  $sc = $root.CurrentScenario

  # scenario exists check
  try {
    $name = $sc.InstanceName
    Write-Output ('SCENARIO={0}' -f $name)
  } catch {
    Write-Output ('NO-SCENARIO - create one')
  }

  # set analysis time via object model then propagate
  try {
    $sc.StartTime = '26 Dec 2026 00:00:00.000'
    $sc.StopTime = '26 Dec 2026 02:00:00.000'
    $root.ExecuteCommand('SetAnalysisTime / * "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000"')
    Write-Output 'TIME-OK'
  } catch {
    Write-Output ('TIME-FAIL: {0}' -f $_.Exception.Message)
  }

  # create two satellites via Connect
  try {
    $root.ExecuteCommand('New / Satellite Probe4/Sat1')
    $root.ExecuteCommand('New / Satellite Probe4/Sat2')
    Write-Output 'SATS-CREATED'
  } catch {
    Write-Output ('SAT-CREATE-FAIL: {0}' -f $_.Exception.Message)
  }

  # classical J2 state via Connect (a=7000km/7100km, e=0, i=35, RAAN 155, argp 0, M 0/352)
  try {
    $root.ExecuteCommand('SetState */Satellite/Sat1 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7000000.0 0.0 35.0 155.0 0.0 0.0')
    $root.ExecuteCommand('SetState */Satellite/Sat2 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7100000.0 0.0 35.0 155.0 0.0 352.0')
    Write-Output 'SETSTATE-OK'
  } catch {
    Write-Output ('SETSTATE-FAIL: {0}' -f $_.Exception.Message)
  }

  # compute access Sat1 -> Sat2 via object model
  try {
    $sat1 = $sc.Children.Item('Sat1')
    $sat2 = $sc.Children.Item('Sat2')
    $access = $sat1.GetAccessToObject($sat2)
    $access.ComputeAccess()
    $n = $access.ComputedAccessIntervalTimes.Count
    Write-Output ('ACCESS-COUNT={0}' -f $n)
    if ($n -gt 0) {
      $first = $access.ComputedAccessIntervalTimes.GetElement(0, 0)
      $second = $access.ComputedAccessIntervalTimes.GetElement(0, 1)
      Write-Output ('FIRST-WINDOW: {0} -> {1}' -f $first, $second)
    }
  } catch {
    Write-Output ('ACCESS-FAIL: {0}' -f $_.Exception.Message)
  }

  try { $app.Quit() } catch {
    Write-Output ('QUIT-FAIL (will force kill): {0}' -f $_.Exception.Message)
  }
  Write-Output 'PROBE4-END'
} catch {
  $msg = 'PROBE4-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg
}
