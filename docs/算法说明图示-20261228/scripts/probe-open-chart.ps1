# DOC06 证据：Visio COM 重开单个 vsdx，遍历 1-D 连接线，输出 BeginX/EndX 公式与 GlueType
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File probe-open-chart.ps1 -Vsdx "<路径>"
param([string]$Vsdx = '')
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
function Log([string]$m) { [Console]::Out.WriteLine($m); [Console]::Out.Flush() }

if ($Vsdx -eq '') { throw '缺少 -Vsdx 参数' }
$GluePat = 'PAR(PNT(Sheet.'

Log ('OPEN-BEGIN ' + $Vsdx)
$v = New-Object -ComObject Visio.Application
$v.Visible = $true
$v.AlertResponse = 1
$d = $v.Documents.Open($Vsdx)
$p = $d.Pages.Item(1)
Log ('OPENED shapes=' + $p.Shapes.Count + ' documents=' + $v.Documents.Count)
$n1d = 0; $nOk = 0
for ($i = 1; $i -le $p.Shapes.Count; $i++) {
  $s = $p.Shapes.Item($i)
  if ($s.OneD -eq 0) { continue }
  $n1d++
  $bf = $s.Cells('BeginX').FormulaU
  $ef = $s.Cells('EndX').FormulaU
  $gt = -1
  try { $gt = [int]$s.Cells('GlueType').ResultIU } catch { $gt = -1 }
  $bg = $bf.StartsWith($GluePat)
  $eg = $ef.StartsWith($GluePat)
  if ($bg -and $eg) { $nOk++ }
  Log ('  1D id=' + $s.ID + ' begin=' + $(if ($bg) { '粘连' } else { '裸:' + $bf }) + ' end=' + $(if ($eg) { '粘连' } else { '裸:' + $ef }) + ' glue=' + $gt)
}
Log ('SUMMARY 1D=' + $n1d + ' 两端公式粘连=' + $nOk + '（链内关节端点的粘连由页面 <Connect> 记录承载，见 check-gra02-glue.py 全量核对）')
$d.Saved = $true
$d.Close()
$v.Quit()
Log 'OPEN-END'
