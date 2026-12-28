# GRA02 探针脚本：验证 Visio COM 增量能力（文本/字体/菱形/箭头/虚线/中文路径/导出分辨率）
# 仅写入 %TEMP% 下的探针目录与图示目录下的临时 PNG（用后即删），不产生正式交付物。
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$tmpBase = [System.IO.Path]::GetTempPath()
$probeDir = Join-Path $tmpBase ('gra02-probe-' + (Get-Date -Format 'HHmmss'))
New-Item -ItemType Directory -Path $probeDir -Force | Out-Null
# 中文路径测试目录（放在图示目录下，用后删除）
$cnDir = 'G:\5-YG\space-ground-visible\docs\算法说明图示-20261228\scripts\_probe-cn-测试'
New-Item -ItemType Directory -Path $cnDir -Force | Out-Null

Write-Output ('probeDir = ' + $probeDir)

$visio = New-Object -ComObject Visio.Application
$visio.Visible = $false
$visio.AlertResponse = 1
$visio.Visible = $false

$doc = $visio.Documents.Add('')
$page = $doc.Pages.Item(1)

# ---- 字体表 ----
$yaheiId = $null
$fontsSeen = New-Object System.Collections.Generic.List[string]
$fc = $doc.Fonts.Count
for ($i = 1; $i -le $fc; $i++) {
    $f = $doc.Fonts.Item($i)
    $fontsSeen.Add($f.Name)
    if ($f.Name -ieq 'Microsoft YaHei') { $yaheiId = $f.ID }
}
Write-Output ('doc.Fonts.Count = ' + $fc)
Write-Output ('MicrosoftYaHeiId = ' + $yaheiId)
Write-Output ('first10fonts = ' + (($fontsSeen | Select-Object -First 10) -join ', '))

# ---- 页面尺寸 ----
$page.PageSheet.Cells('PageWidth').FormulaU = '8 in'
$page.PageSheet.Cells('PageHeight').FormulaU = '5 in'

# ---- 矩形 + 文本 ----
$r1 = $page.DrawRectangle(0.5, 3.6, 4.5, 2.6)
$r1.Text = "中文矩形测试：视线长度为零或被遮挡" + [char]10 + "第二行 English 123"
$r1.Cells('FillForegnd').FormulaU = 'RGB(232,240,254)'
$r1.Cells('LineColor').FormulaU = 'RGB(59,110,165)'
$r1.Cells('LineWeight').FormulaU = '1 pt'

# 字体设置方式逐一尝试
$fontTried = @()
try { $r1.Cells('Char.Font').FormulaU = '"Microsoft YaHei"'; $fontTried += ('name-literal OK, formula=' + $r1.Cells('Char.Font').FormulaU) } catch { $fontTried += ('name-literal FAIL: ' + $_.Exception.Message) }
try { $r1.Cells('Char.AsianFont').FormulaU = '"Microsoft YaHei"'; $fontTried += ('asian name-literal OK, formula=' + $r1.Cells('Char.AsianFont').FormulaU) } catch { $fontTried += ('asian name-literal FAIL: ' + $_.Exception.Message) }
try { $r1.Cells('Char.Size').FormulaU = '11 pt'; $fontTried += ('size OK') } catch { $fontTried += ('size FAIL: ' + $_.Exception.Message) }

# FONTTOID 尝试（放在第二个形状上，避免污染第一个）
$r2 = $page.DrawRectangle(5.0, 3.6, 7.5, 2.6)
$r2.Text = "FONTTOID 测试"
try { $r2.Cells('Char.Font').FormulaU = 'FONTTOID("Microsoft YaHei")'; $fontTried += ('FONTTOID OK, formula=' + $r2.Cells('Char.Font').FormulaU) } catch { $fontTried += ('FONTTOID FAIL: ' + $_.Exception.Message) }
# 数字 ID 尝试（第三个形状）
$r3 = $page.DrawRectangle(5.0, 2.4, 7.5, 1.4)
$r3.Text = "数字ID测试"
if ($null -ne $yaheiId) {
    try { $r3.Cells('Char.Font').FormulaU = [string]$yaheiId; $fontTried += ('numericID OK, formula=' + $r3.Cells('Char.Font').FormulaU) } catch { $fontTried += ('numericID FAIL: ' + $_.Exception.Message) }
}

# ---- 圆角矩形（Rounding） ----
$rr = $page.DrawRectangle(0.5, 2.2, 4.5, 1.5)
$rr.Text = "圆角矩形（起始/结束）"
$rr.Cells('Rounding').FormulaU = '0.18 in'
$rr.Cells('FillForegnd').FormulaU = 'RGB(226,240,217)'

# ---- 菱形（DrawPolyline） ----
$diaOk = 'FAIL'
try {
    $cx = 6.25; $cy = 1.95; $dw = 2.5; $dh = 1.4
    $pts = [double[]]@(($cx), ($cy + $dh/2), ($cx + $dw/2), ($cy), ($cx), ($cy - $dh/2), ($cx - $dw/2), ($cy), ($cx), ($cy + $dh/2))
    $dia = $page.DrawPolyline($pts, 0)
    $dia.Text = "被遮挡？"
    $dia.Cells('FillForegnd').FormulaU = 'RGB(255,242,204)'
    $diaOk = 'OK shapes=' + $page.Shapes.Count
} catch { $diaOk = 'FAIL: ' + $_.Exception.Message }
Write-Output ('DrawPolylineDiamond = ' + $diaOk)

# ---- 箭头样式对比（EndArrow 4 / 5 / 13） ----
foreach ($a in 4,5,13) {
    $ln = $page.DrawLine(0.6, (0.9 + ($a - 4) * 0.35), 3.2, (0.9 + ($a - 4) * 0.35))
    $ln.Cells('EndArrow').FormulaU = [string]$a
    $ln.Cells('LineWeight').FormulaU = '1.2 pt'
}
# 虚线
$dl = $page.DrawLine(3.6, 0.6, 7.4, 0.6)
$dl.Cells('LinePattern').FormulaU = '2'
$dl.Cells('LineWeight').FormulaU = '1 pt'

# ---- 粗体 ----
$tt = $page.DrawRectangle(2.0, 4.55, 6.0, 4.95)
$tt.Text = "标题粗体测试 F1 可见性判定主流程"
$tt.Cells('Char.Style').FormulaU = '1'
$tt.Cells('Char.Size').FormulaU = '16 pt'
$tt.Cells('LinePattern').FormulaU = '0'
$tt.Cells('FillPattern').FormulaU = '0'

# ---- 导出 PNG（ASCII 路径 + 中文路径） ----
$pngAscii = Join-Path $probeDir 'probe.png'
$page.Export($pngAscii)
$pngCn = Join-Path $cnDir 'probe-中文.png'
try {
    $page.Export($pngCn)
    Write-Output ('exportCN = OK size=' + (Get-Item -LiteralPath $pngCn).Length)
} catch { Write-Output ('exportCN = FAIL: ' + $_.Exception.Message) }

# ---- 解析 PNG IHDR（宽高 -> 实际导出 DPI） ----
function Get-PngInfo($path) {
    $b = [System.IO.File]::ReadAllBytes($path)
    $magicOk = (($b[0] -eq 0x89) -and ($b[1] -eq 0x50) -and ($b[2] -eq 0x4E) -and ($b[3] -eq 0x47))
    $w = (($b[16] * 256 + $b[17]) * 256 + $b[18]) * 256 + $b[19]
    $h = (($b[20] * 256 + $b[21]) * 256 + $b[22]) * 256 + $b[23]
    return "magic=$magicOk w=$w h=$h"
}
Write-Output ('pngAscii = ' + (Get-PngInfo $pngAscii))

# ---- SaveAs vsdx（中文路径） ----
$vsdCn = Join-Path $cnDir 'probe-中文.vsdx'
try {
    $doc.SaveAs($vsdCn)
    Write-Output ('saveAsCN = OK size=' + (Get-Item -LiteralPath $vsdCn).Length)
} catch { Write-Output ('saveAsCN = FAIL: ' + $_.Exception.Message) }

$doc.Saved = $true
$doc.Close()
$visio.Quit()
[System.Runtime.InteropServices.Marshal]::ReleaseComObject($visio) | Out-Null

Write-Output ('fontTried:')
$fontTried | ForEach-Object { Write-Output ('  ' + $_) }
Write-Output '--- tasklist VISIO ---'
$tl = & tasklist 2>$null | Select-String -Pattern 'VISIO' -SimpleMatch
if ($tl) { $tl | ForEach-Object { Write-Output $_.ToString() } } else { Write-Output 'no VISIO.EXE residual' }
