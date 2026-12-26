# STK full probe: visible launch, wait for engine, run Connect command, quit.
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  $app.UserControl = $true
  Write-Output 'APP-CREATED'

  $ready = $false
  for ($i = 1; $i -le 24; $i++) {
    Start-Sleep -Seconds 5
    $p = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue
    $alive = ($null -ne $p)
    $title = ''
    if ($alive) {
      $withTitle = @($p | Where-Object { $_.MainWindowTitle -ne '' })
      if ($withTitle.Count -gt 0) { $title = $withTitle[0].MainWindowTitle }
    }
    $v = ''
    try { $v = $app.Version } catch { $v = 'ERR' }
    $msg = 'WAIT t={0}s alive={1} title=[{2}] version=[{3}]' -f ($i * 5), $alive, $title, $v
    Write-Output $msg
    if ($v -ne '' -and $v -ne 'ERR') { $ready = $true; break }
    if (-not $alive) { Write-Output 'PROCESS-DIED'; break }
  }
  $msg2 = 'READY={0}' -f $ready
  Write-Output $msg2

  if ($ready) {
    try {
      $root = $app.Personality2
      $r = $root.ExecuteCommand('GetConnectors /')
      $msg3 = 'EXEC-OK: {0}' -f $r[0]
      Write-Output $msg3
    } catch {
      $msg4 = 'EXEC-FAIL: {0}' -f $_.Exception.Message
      Write-Output $msg4
    }
  }

  $app.Quit()
  Write-Output 'PROBE2-END'
} catch {
  $msg5 = 'PROBE2-FAIL: {0}' -f $_.Exception.Message
  Write-Output $msg5
}
