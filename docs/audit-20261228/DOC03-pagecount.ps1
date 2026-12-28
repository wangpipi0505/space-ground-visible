# DOC03 辅助：只读打开目标 docx，重分页并实测页数（V6）
$ErrorActionPreference = 'Stop'
$docx = 'G:\5-YG\space-ground-visible\docs\可见窗口算法说明-20261228.docx'
$wpsBefore = @(Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
$word = New-Object -ComObject Word.Application
$word.Visible = $false; $word.DisplayAlerts = 0
try {
  $doc = $word.Documents.Open($docx, $false, $true)   # ReadOnly=$true
  $doc.Repaginate()
  $pages = $doc.ComputeStatistics(2)
  $inl = $doc.InlineShapes.Count
  $doc.Close(0)
  Write-Output ("PAGES={0} InlineShapes={1}" -f $pages, $inl)
  @{ pages = $pages; inlineShapes = $inl; method = 'ReadOnly Open + Repaginate + ComputeStatistics(wdStatisticPages)' } |
    ConvertTo-Json | Out-File -FilePath 'G:\5-YG\space-ground-visible\tmp-doc03\doc03-pagecount.json' -Encoding utf8
} catch {
  Write-Output ("ERROR: {0}" -f $_.Exception.Message)
  exit 1
} finally {
  try { $word.Quit() } catch { Write-Output 'Quit RPC 异常（WPS 常见，进程随后核查）' }
  try { [GC]::Collect(); [GC]::WaitForPendingFinalizers() } catch {}
}
Start-Sleep -Seconds 3
$left = @((Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }) | Where-Object { $wpsBefore -notcontains $_ })
$ww = @(Get-Process -Name WINWORD -ErrorAction SilentlyContinue)
$vs = @(Get-Process -Name VISIO -ErrorAction SilentlyContinue)
Write-Output ("进程核查: 我拉起的wps残留={0} WINWORD={1} VISIO={2}" -f $left.Count, $ww.Count, $vs.Count)
foreach ($p in $left) { try { Stop-Process -Id $p -Force } catch {} }
if ($ww.Count -gt 0 -or $vs.Count -gt 0 -or $left.Count -gt 0) { exit 5 }
exit 0
