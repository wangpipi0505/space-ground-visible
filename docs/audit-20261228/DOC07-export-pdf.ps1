# DOC07 第四步：把修复后的算法说明 docx 导出为版面复核 PDF（入库作证据）。
# 输出：docs\audit-20261228\DOC07-版面复核.pdf（38/39 页，与 docx 同一 WPS 渲染引擎所见即所得）。
# 打开只读、不回写原文档；进程收尾仅清理本脚本拉起的实例。
$ErrorActionPreference = 'Stop'
$base = 'G:\5-YG\space-ground-visible'
$docx = Join-Path $base 'docs\可见窗口算法说明-20261228.docx'
$pdf  = Join-Path $base 'docs\audit-20261228\DOC07-版面复核.pdf'
$wpsBefore = @(Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
$doc = $null; $word = $null
try {
  $word = New-Object -ComObject Word.Application
  $word.Visible = $false
  $word.DisplayAlerts = 0
  Write-Output ("COM 自报: Name={0} Version={1}" -f $word.Name, $word.Version)
  $doc = $word.Documents.Open($docx, $true)   # ReadOnly，复核导出不落盘原文档
  $doc.Repaginate()
  $pages = $doc.ComputeStatistics(2)
  Write-Output ("页数={0}" -f $pages)
  $doc.ExportAsFixedFormat($pdf, 17)          # 17 = wdExportFormatPDF
  Write-Output ("PDF 已导出: {0}" -f $pdf)
  $doc.Close(0); $doc = $null
  try { $word.Quit() } catch { Write-Output 'Quit 时 COM 断连（进程已退出，忽略）' }
  $word = $null
  [GC]::Collect(); [GC]::WaitForPendingFinalizers()
  Start-Sleep -Seconds 2
  $mine = @((Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }) | Where-Object { $wpsBefore -notcontains $_ })
  foreach ($p in $mine) { try { Stop-Process -Id $p -Force -ErrorAction Stop } catch {} }
  $left = @((Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }) | Where-Object { $wpsBefore -notcontains $_ })
  Write-Output ("进程收尾: 我拉起的wps残留={0}" -f $left.Count)
  $meta = [ordered]@{ pages = $pages; pdf = $pdf; exportedAt = (Get-Date -Format 'yyyy-MM-dd HH:mm:ss') }
  $meta | ConvertTo-Json | Out-File -FilePath (Join-Path $base 'tmp-doc07\doc07-pdf-export.json') -Encoding utf8
  exit 0
}
catch {
  Write-Output ("ERROR: {0}" -f $_.Exception.Message)
  if ($doc) { try { $doc.Close(0) } catch {} }
  if ($word) { try { $word.Quit() } catch {} }
  exit 1
}
