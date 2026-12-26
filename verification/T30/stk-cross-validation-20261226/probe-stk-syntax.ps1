# STK probe7: scenario via proven form, satellite via Connect syntax variants.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  Write-Output 'APP-CREATED'
  Start-Sleep -Seconds 8
  $root = $app.Personality2

  $root.ExecuteCommand('New / Scenario Probe7') | Out-Null
  Start-Sleep -Seconds 2
  $sc = $root.CurrentScenario
  Write-Output ('SCENARIO={0}' -f $sc.InstanceName)

  $created = $false
  # variant A: no slash after New
  try {
    $root.ExecuteCommand('New Satellite Probe7/Sat1') | Out-Null
    Write-Output 'VAR-A-OK (New Satellite Probe7/Sat1)'
    $created = $true
  } catch {
    Write-Output ('VAR-A-FAIL: {0}' -f $_.Exception.Message)
  }
  # variant B: leading star path
  if (-not $created) {
    try {
      $root.ExecuteCommand('New Satellite */Sat1') | Out-Null
      Write-Output 'VAR-B-OK (New Satellite */Sat1)'
      $created = $true
    } catch {
      Write-Output ('VAR-B-FAIL: {0}' -f $_.Exception.Message)
    }
  }
  # variant C: object model with enum guessed via parseable type name
  if (-not $created) {
    try {
      $sc.Children.New('eSatellite', 'Sat1') | Out-Null
      Write-Output 'VAR-C-OK (Children.New eSatellite)'
      $created = $true
    } catch {
      Write-Output ('VAR-C-FAIL: {0}' -f $_.Exception.Message)
    }
  }

  if ($created) {
    try {
      $root.ExecuteCommand('SetState */Satellite/Sat1 Classical J2Perturbation "26 Dec 2026 00:00:00.000" "26 Dec 2026 02:00:00.000" 60 ITRF95 6378137.0 298.257223563 7000000.0 0.0 35.0 155.0 0.0 0.0') | Out-Null
      Write-Output 'SETSTATE-OK'
    } catch {
      Write-Output ('SETSTATE-FAIL: {0}' -f $_.Exception.Message)
    }
    try {
      $sat1 = $sc.Children.Item('Sat1')
      $n = $sat1.PropagatorType
      Write-Output ('PROPAGATOR={0}' -f $n)
    } catch {
      Write-Output ('PROPTYPE-FAIL: {0}' -f $_.Exception.Message)
    }
  }

  Write-Output 'PROBE7-END'
} catch {
  $msg = 'PROBE7-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg
}
