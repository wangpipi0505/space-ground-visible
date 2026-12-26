# STK 可见启动探针：观察引擎初始化、窗口标题与版本变化（诊断用，非交付物）
try {
  $app = New-Object -ComObject STK11.Application
  $app.Visible = $true
  $app.UserControl = $true
  for ($i = 0; $i -lt 18; $i++) {
    Start-Sleep -Seconds 5
    $p = Get-Process -Name 'AgUiApplication' -ErrorAction SilentlyContinue
    $title = ''
    if ($p) {
      $withTitle = @($p | Where-Object { $_.MainWindowTitle -ne '' })
      if ($withTitle.Count -gt 0) { $title = $withTitle[0].MainWindowTitle }
    }
    $v = ''
    try { $v = $app.Version } catch { }
    $elapsed = $i * 5
    Write-Output ("t=${elapsed}s proc=" + ($null -ne $p) + " title=[" + $title + "] version=[" + $v + "]")
    if ($v -ne '') { break }
  }
  $app.Quit()
  Write-Output 'PROBE-END-QUIT'
} catch {
  Write-Output ('VISIBLE-FAIL: ' + $_.Exception.Message)
}
