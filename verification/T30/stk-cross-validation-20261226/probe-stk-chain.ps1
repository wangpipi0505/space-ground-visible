# STK probe5: full chain with explicit scenario creation.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Write-Output 'APP-CREATED'
  Start-Sleep -Seconds 8
  $root = $app.Personality2

  # 1. create scenario (New returns no data - do not index the result)
  try {
    $root.ExecuteCommand('New / Scenario Probe5') | Out-Null
    Write-Output 'NEW-SCEN-CMD-SENT'
  } catch {
    Write-Output ('NEW-SCEN-FAIL: {0}' -f $_.Exception.Message)
  }
  Start-Sleep -Seconds 3
  try {
    $sc = $root.CurrentScenario
    Write-Output ('SCENARIO={0}' -f $sc.InstanceName)
  } catch {
    Write-Output ('CURRENT-SCEN-FAIL: {0}' -f $_.Exception.Message)
  }

  # 2. create satellites
  try {
    $root.ExecuteCommand('New / Satellite Probe5/Sat1') | Out-Null
    $root.ExecuteCommand('New / Satellite Probe5/Sat2') | Out-Null
    Write-Output 'SATS-CREATED'
  } catch {
    Write-Output ('SAT-CREATE-FAIL: {0}' -f $_.Exception.Message)
  }

  # 3. classical J2 state
  try {
    $root.ExecuteCommand('SetState */Satellite/Sat1 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7000000.0 0.0 35.0 155.0 0.0 0.0') | Out-Null
    $root.ExecuteCommand('SetState */Satellite/Sat2 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7100000.0 0.0 35.0 155.0 0.0 352.0') | Out-Null
    Write-Output 'SETSTATE-OK'
  } catch {
    Write-Output ('SETSTATE-FAIL: {0}' -f $_.Exception.Message)
  }

  # 4. access Sat1 -> Sat2
  try {
    $sc = $root.CurrentScenario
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

  Write-Output 'PROBE5-END'
} catch {
  $msg = 'PROBE5-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg
}
