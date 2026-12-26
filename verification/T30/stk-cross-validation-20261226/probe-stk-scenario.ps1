# STK probe3: visible launch, create scenario, verify engine really works.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  $app.UserControl = $true
  Write-Output 'APP-CREATED'
  Start-Sleep -Seconds 10

  $root = $app.Personality2
  Write-Output 'ROOT-OK'

  try {
    $r1 = $root.ExecuteCommand('New / Scenario Probe3')
    Write-Output ('NEW-SCEN-OK: {0}' -f $r1[0])
  } catch {
    Write-Output ('NEW-SCEN-FAIL: {0}' -f $_.Exception.Message)
  }

  try {
    $r2 = $root.ExecuteCommand('GetConnectors /')
    Write-Output ('GETCONN-OK: {0}' -f $r2[0])
  } catch {
    Write-Output ('GETCONN-FAIL: {0}' -f $_.Exception.Message)
  }

  try {
    $t = $root.CurrentScenario.InstanceName
    Write-Output ('SCEN-NAME-OK: {0}' -f $t)
  } catch {
    Write-Output ('SCEN-NAME-FAIL: {0}' -f $_.Exception.Message)
  }

  $app.Quit()
  Write-Output 'PROBE3-END'
} catch {
  $msg = 'PROBE3-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg
}
