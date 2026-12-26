# STK probe6: object-model creation + Connect state + access.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Write-Output 'APP-CREATED'
  Start-Sleep -Seconds 8
  $root = $app.Personality2

  $root.ExecuteCommand('New / Scenario Probe6') | Out-Null
  Start-Sleep -Seconds 2
  $sc = $root.CurrentScenario
  Write-Output ('SCENARIO={0}' -f $sc.InstanceName)

  # create satellites via object model (string enum works in late-bound COM)
  try {
    $sc.Children.New('eSatellite', 'Sat1') | Out-Null
    $sc.Children.New('eSatellite', 'Sat2') | Out-Null
    Write-Output 'SATS-CREATED-OM'
  } catch {
    Write-Output ('SAT-CREATE-OM-FAIL: {0}' -f $_.Exception.Message)
  }

  # classical J2 state via Connect
  try {
    $root.ExecuteCommand('SetState */Satellite/Sat1 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7000000.0 0.0 35.0 155.0 0.0 0.0') | Out-Null
    $root.ExecuteCommand('SetState */Satellite/Sat2 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7100000.0 0.0 35.0 155.0 0.0 352.0') | Out-Null
    Write-Output 'SETSTATE-OK'
  } catch {
    Write-Output ('SETSTATE-FAIL: {0}' -f $_.Exception.Message)
  }

  # access
  try {
    $sat1 = $sc.Children.Item('Sat1')
    $sat2 = $sc.Children.Item('Sat2')
    $access = $sat1.GetAccessToObject($sat2)
    $access.ComputeAccess()
    $n = $access.ComputedAccessIntervalTimes.Count
    Write-Output ('ACCESS-COUNT={0}' -f $n)
    if ($n -gt 0) {
      $s0 = $access.ComputedAccessIntervalTimes.GetElement(0, 0)
      $s1 = $access.ComputedAccessIntervalTimes.GetElement(0, 1)
      Write-Output ('FIRST-WINDOW: {0} -> {1}' -f $s0, $s1)
    }
  } catch {
    Write-Output ('ACCESS-FAIL: {0}' -f $_.Exception.Message)
  }

  Write-Output 'PROBE6-END'
} catch {
  $msg = 'PROBE6-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg
}
