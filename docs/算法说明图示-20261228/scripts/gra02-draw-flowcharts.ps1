# =====================================================================
# GRA02：Visio 绘制算法流程图 F1–F5（docs/算法说明图示-20261228/）
# 依据：docs/算法说明图示-20261228/00-图示方案.md §4 流程图清单
#       docs/可见窗口算法说明-20261228.md §1.2、§4–§8（图中文字全部取自该文档现行口径）
# 运行：powershell -NoProfile -ExecutionPolicy Bypass -File gra02-draw-flowcharts.ps1 [-Charts F1,F2,F3,F4,F5]
# 产出：<文件名>.vsdx + <文件名>.png（每图独立 Visio 会话，SaveAs + Page.Export，退出并校验进程）
# 自检：每行文字按 Microsoft YaHei 实测宽度校验节点可用宽度，超宽记入告警清单（Ovw）
# =====================================================================
param([string[]]$Charts = @('F1','F2','F3','F4','F5'))

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$OutDir = 'G:\5-YG\space-ground-visible\docs\算法说明图示-20261228'
$FONT = 'Microsoft YaHei'

# ---- 配色（与 00-图示方案.md §6 S1 配色体系一致的浅色工作版） ----
$COL = @{
  procFill  = 'RGB(232,240,254)'; procLine  = 'RGB(59,110,165)'
  decFill   = 'RGB(255,242,204)'; decLine   = 'RGB(191,144,0)'
  startFill = 'RGB(226,240,217)'; startLine = 'RGB(84,130,53)'
  outFill   = 'RGB(252,234,214)'; outLine   = 'RGB(197,90,17)'
  invisFill = 'RGB(250,235,235)'; invisLine = 'RGB(214,69,69)'
  noteFill  = 'RGB(247,247,242)'; noteLine  = 'RGB(150,150,150)'
  sideFill  = 'RGB(245,241,250)'; sideLine  = 'RGB(103,78,167)'
  arrow     = 'RGB(80,92,104)'
  text      = 'RGB(30,34,40)'
  gray      = 'RGB(110,116,124)'
  hdr       = 'RGB(59,110,165)'
}

# ---- 文本测量（System.Drawing + Microsoft YaHei，Point 单位） ----
Add-Type -AssemblyName System.Drawing
$script:MeasBmp = New-Object System.Drawing.Bitmap 8, 8
$script:MeasG = [System.Drawing.Graphics]::FromImage($script:MeasBmp)
$script:MeasG.PageUnit = [System.Drawing.GraphicsUnit]::Point
$script:MeasFonts = @{}

function Get-Font([double]$Pt) {
  $k = [string]$Pt
  if (-not $script:MeasFonts.ContainsKey($k)) {
    $script:MeasFonts[$k] = New-Object System.Drawing.Font($FONT, $Pt)
  }
  return $script:MeasFonts[$k]
}

function Measure-TextW([string]$S, [double]$Pt) {
  $f = Get-Font $Pt
  $sz = $script:MeasG.MeasureString($S, $f, 100000, [System.Drawing.StringFormat]::GenericTypographic)
  return [math]::Max(($sz.Width / 72.0), 0.01)
}

function Get-LineH([double]$Pt) {
  return (Get-Font $Pt).GetHeight($script:MeasG) / 72.0
}

function Inv([double]$V) {
  return $V.ToString('0.####', [System.Globalization.CultureInfo]::InvariantCulture)
}

# ---- 溢出告警与包围盒跟踪 ----
$script:Ovw = New-Object System.Collections.Generic.List[string]
$script:BBX1 = 1e9; $script:BBY1 = 1e9; $script:BBX2 = -1e9; $script:BBY2 = -1e9

function Track-BB([double]$X1, [double]$Y1, [double]$X2, [double]$Y2) {
  if ($X1 -lt $script:BBX1) { $script:BBX1 = $X1 }
  if ($Y1 -lt $script:BBY1) { $script:BBY1 = $Y1 }
  if ($X2 -gt $script:BBX2) { $script:BBX2 = $X2 }
  if ($Y2 -gt $script:BBY2) { $script:BBY2 = $Y2 }
}

function Init-BB { $script:BBX1 = 1e9; $script:BBY1 = 1e9; $script:BBX2 = -1e9; $script:BBY2 = -1e9 }

# ---- 节点尺寸计算（含文字适配与告警） ----
function Get-NodeSize {
  param([string]$Kind, [double]$W, [string[]]$Lines, [double]$Pt,
        [double]$MinW = 0, [double]$MinH = 0, [double]$MaxW = 0,
        [string]$Tag = 'node', [double]$PadH = 0.14)
  $lh = Get-LineH $Pt
  $tw = 0.0
  foreach ($l in $Lines) {
    $lw = Measure-TextW $l $Pt
    if ($lw -gt $tw) { $tw = $lw }
  }
  $textH = $Lines.Count * $lh * 1.06
  if ($Kind -eq 'diamond') {
    $h = $textH + 1.30
    if ($h -lt $MinH) { $h = $MinH }
    if ($textH / $h -gt 0.60) { $h = $textH / 0.60 }
    $needW = $tw / ((1 - $textH / $h) * 0.90)
    $w = $needW
    if ($w -lt $MinW) { $w = $MinW }
    if ($MaxW -gt 0 -and $needW -gt $MaxW) {
      $script:Ovw.Add(('{0}: 菱形需宽 {1:N2}in > 上限 {2}in' -f $Tag, $needW, $MaxW))
    }
  } else {
    $h = $textH + 2 * $PadH
    if ($h -lt $MinH) { $h = $MinH }
    $w = $W
    if ($tw -gt ($w - 0.30)) {
      $script:Ovw.Add(('{0}: 行宽 {1:N2}in > 可用 {2:N2}in（{3}）' -f $Tag, $tw, ($w - 0.30), ($Lines -join ' / ')))
    }
  }
  return @([math]::Round($w, 3), [math]::Round($h, 3))
}

# ---- 绘制节点 ----
function New-Node {
  param($Page, [string]$Kind, [double]$Cx, [double]$Cy, [double]$W, [string[]]$Lines, [double]$Pt,
        [string]$Fill, [string]$LineColor, [string]$Tag,
        [double]$MinW = 0, [double]$MinH = 0, [double]$MaxW = 0,
        [switch]$Dashed, [double]$PadH = 0.14)
  $size = Get-NodeSize -Kind $Kind -W $W -Lines $Lines -Pt $Pt -MinW $MinW -MinH $MinH -MaxW $MaxW -Tag $Tag -PadH $PadH
  $w = $size[0]; $h = $size[1]
  if ($Kind -eq 'diamond') {
    $pts = [double[]]@($Cx, ($Cy + $h / 2), ($Cx + $w / 2), $Cy, $Cx, ($Cy - $h / 2), ($Cx - $w / 2), $Cy, $Cx, ($Cy + $h / 2))
    $s = $Page.DrawPolyline($pts, 0)
  } else {
    $s = $Page.DrawRectangle(($Cx - $w / 2), ($Cy - $h / 2), ($Cx + $w / 2), ($Cy + $h / 2))
    if ($Kind -eq 'round') { $s.Cells('Rounding').FormulaU = '0.16 in' }
  }
  $s.Text = [string]::Join("`n", $Lines)
  $s.Cells('FillForegnd').FormulaU = $Fill
  $s.Cells('FillPattern').FormulaU = '1'
  $s.Cells('LineColor').FormulaU = $LineColor
  $s.Cells('LineWeight').FormulaU = '1 pt'
  if ($Dashed) { $s.Cells('LinePattern').FormulaU = '2' }
  if ($Kind -eq 'labelbox') {
    $s.Cells('FillPattern').FormulaU = '0'
    $s.Cells('LinePattern').FormulaU = '0'
    $s.Cells('LineColor').FormulaU = 'RGB(255,255,255)'
  }
  $s.Cells('Char.Font').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'
  $s.Cells('Char.AsianFont').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'
  $s.Cells('Char.Size').FormulaU = (Inv $Pt) + ' pt'
  $s.Cells('Char.Color').FormulaU = $COL.text
  $s.Cells('LeftMargin').FormulaU = '0.06 in'
  $s.Cells('RightMargin').FormulaU = '0.06 in'
  $s.Cells('TopMargin').FormulaU = '0.04 in'
  $s.Cells('BottomMargin').FormulaU = '0.04 in'
  Track-BB ($Cx - $w / 2) ($Cy - $h / 2) ($Cx + $w / 2) ($Cy + $h / 2)
  return @($s, $w, $h)
}

# ---- 纯文字标签 ----
function New-Label {
  param($Page, [double]$Cx, [double]$Cy, [string]$Text, [double]$Pt, [string]$ColorHex,
        [switch]$Bold, [double]$BoxW = 0, [double]$BoxH = 0, [switch]$Left)
  if ($BoxW -le 0) { $BoxW = (Measure-TextW $Text $Pt) + 0.2 }
  if ($BoxH -le 0) { $BoxH = (Get-Font $Pt).GetHeight($script:MeasG) / 72.0 + 0.08 }
  $s = $Page.DrawRectangle(($Cx - $BoxW / 2), ($Cy - $BoxH / 2), ($Cx + $BoxW / 2), ($Cy + $BoxH / 2))
  $s.Text = $Text
  $s.Cells('LinePattern').FormulaU = '0'
  $s.Cells('FillPattern').FormulaU = '0'
  $s.Cells('Char.Font').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'
  $s.Cells('Char.AsianFont').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'
  $s.Cells('Char.Size').FormulaU = (Inv $Pt) + ' pt'
  $s.Cells('Char.Color').FormulaU = $ColorHex
  if ($Bold) { $s.Cells('Char.Style').FormulaU = '1' }
  if ($Left) { $s.Cells('Para.HorzAlign').FormulaU = '0' }
  Track-BB ($Cx - $BoxW / 2) ($Cy - $BoxH / 2) ($Cx + $BoxW / 2) ($Cy + $BoxH / 2)
  return $s
}

function Add-BranchLabel {
  param($Page, [double]$Cx, [double]$Cy, [string]$Txt)
  $col = $COL.text
  if ($Txt -eq '是') { $col = 'RGB(84,130,53)' }
  if ($Txt -eq '否') { $col = 'RGB(192,57,43)' }
  [void](New-Label -Page $Page -Cx $Cx -Cy $Cy -Text $Txt -Pt 12 -ColorHex $col -Bold)
}

# ---- 折线箭头 ----
function New-Arrow {
  param($Page, [double[]]$Pts, [switch]$Dashed, [double]$Wt = 1.1, [switch]$NoArrow, [string]$Color = '')
  if ($Color -eq '') { $Color = $COL.arrow }
  if ($Pts.Count -eq 4) {
    $s = $Page.DrawLine($Pts[0], $Pts[1], $Pts[2], $Pts[3])
  } else {
    $s = $Page.DrawPolyline($Pts, 0)
  }
  $s.Cells('LineColor').FormulaU = $Color
  $s.Cells('LineWeight').FormulaU = (Inv $Wt) + ' pt'
  if ($Dashed) { $s.Cells('LinePattern').FormulaU = '2' }
  if (-not $NoArrow) {
    $s.Cells('EndArrow').FormulaU = '5'
    $s.Cells('EndArrowSize').FormulaU = '1'
  }
  $xs = @(); $ys = @()
  for ($i = 0; $i -lt $Pts.Count; $i += 2) { $xs += $Pts[$i]; $ys += $Pts[$i + 1] }
  Track-BB ($xs | Measure-Object -Minimum).Minimum ($ys | Measure-Object -Minimum).Minimum ($xs | Measure-Object -Maximum).Maximum ($ys | Measure-Object -Maximum).Maximum
  return $s
}

# ---- 右栏注记放置（光标下推防重叠） ----
$script:NCur = 0.0
function Place-Note {
  param($Page, [double]$RowCy, [string[]]$Lines, [double]$Pt, [double]$W, [string]$Tag, [double]$NoteX = 0, [switch]$Dashed)
  $kind = 'note'
  $fill = $COL.noteFill; $lc = $COL.noteLine
  if ($Dashed) { $kind = 'side'; $fill = $COL.sideFill; $lc = $COL.sideLine }
  $sz = Get-NodeSize -Kind 'rect' -W $W -Lines $Lines -Pt $Pt -Tag $Tag
  $h = $sz[1]
  $cy = $RowCy
  if (($cy + $h / 2) -gt $script:NCur) { $cy = $script:NCur - $h / 2 }
  [void](New-Node -Page $Page -Kind $kind -Cx $NoteX -Cy $cy -W $W -Lines $Lines -Pt $Pt -Fill $fill -LineColor $lc -Tag $Tag -Dashed:$Dashed)
  $script:NCur = ($cy - $h / 2) - 0.38
  return $cy
}

# ---- 平移全部形状（内容布局后按页面重排） ----
function Move-All {
  param($Page, [double]$Dx, [double]$Dy)
  $n = $Page.Shapes.Count
  for ($i = 1; $i -le $n; $i++) {
    $s = $Page.Shapes.Item($i)
    $px = $s.Cells('PinX').ResultIU
    $py = $s.Cells('PinY').ResultIU
    $s.Cells('PinX').FormulaU = (Inv ($px + $Dx)) + ' in'
    $s.Cells('PinY').FormulaU = (Inv ($py + $Dy)) + ' in'
  }
}

# ---- 收尾：页面尺寸/标题/来源行/保存/导出 ----
function Finish-Chart {
  param($Doc, $Page, [string]$Name, [double]$PageW, [string]$Title, [string]$Subtitle, [string]$SourceLine)
  $contentH = - $script:BBY1
  $contentW = $script:BBX2 - $script:BBX1
  $pageH = [math]::Round(1.45 + $contentH + 0.85, 2)
  if ($PageW -lt 13.4) { $PageW = 13.4 }
  $dx = (($PageW - $contentW) / 2) - $script:BBX1
  $dy = $pageH - 1.45
  Move-All -Page $Page -Dx $dx -Dy $dy
  $Page.PageSheet.Cells('PageWidth').FormulaU = (Inv $PageW) + ' in'
  $Page.PageSheet.Cells('PageHeight').FormulaU = (Inv $pageH) + ' in'
  [void](New-Label -Page $Page -Cx ($PageW / 2) -Cy ($pageH - 0.55) -Text $Title -Pt 20 -ColorHex 'RGB(40,46,54)' -Bold)
  [void](New-Label -Page $Page -Cx ($PageW / 2) -Cy ($pageH - 1.08) -Text $Subtitle -Pt 11 -ColorHex $COL.gray)
  [void](New-Label -Page $Page -Cx (0.3 + ($PageW - 0.6) / 2) -Cy 0.40 -Text $SourceLine -Pt 9 -ColorHex $COL.gray -Left -BoxW ($PageW - 0.6) -BoxH 0.26)
  $vsdx = Join-Path $OutDir ($Name + '.vsdx')
  $png = Join-Path $OutDir ($Name + '.png')
  [void]$Doc.SaveAs($vsdx)
  $Page.Export($png)
  # 导出尺寸自检
  $b = [System.IO.File]::ReadAllBytes($png)
  $magic = (($b[0] -eq 0x89) -and ($b[1] -eq 0x50) -and ($b[2] -eq 0x4E) -and ($b[3] -eq 0x47))
  $w = ((($b[16] * 256 + $b[17]) * 256 + $b[18]) * 256 + $b[19])
  $h = ((($b[20] * 256 + $b[21]) * 256 + $b[22]) * 256 + $b[23])
  Write-Output ('{0}: 页面 {1}×{2}in, 内容 {3}×{4}in, BB X[{5:N2},{6:N2}] Y[{7:N2},{8:N2}], 形状 {9} 个, PNG {10}×{11}px magic={12}' -f $Name, $PageW, $pageH, [math]::Round($contentW, 1), [math]::Round($contentH, 1), $script:BBX1, $script:BBX2, $script:BBY1, $script:BBY2, $Page.Shapes.Count, $w, $h, $magic)
  $Doc.Saved = $true
  $Doc.Close()
}

# =====================================================================
# F1 可见性判定主流程（§1.2 顺序 + §4.1–4.8）
# =====================================================================
function Draw-F1 {
  param($Visio)
  $Doc = $Visio.Documents.Add('')
  $Page = $Doc.Pages.Item(1)
  Init-BB
  $script:NCur = 0.0
  $script:CURY = 0.0
  $mainX = 4.0; $invisX = 9.1; $noteX = 12.85
  $mainW = 6.6; $invisW = 2.7; $noteW = 4.4
  $gap = 0.5
  $prevBot = -1.0

  # 行1：起始
  $lines = @('起始：时刻 t', '观测星位置 p、速度 v，目标位置 q（§4.1）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F1.start'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F1.start')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行2：闸门菱形
  $dl = @('闸门：视线长度为零', '或被地球遮挡？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.0 -MinH 2.0 -MaxW 6.6 -Tag 'F1.gate'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, ($script:CURY))))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.gate' -MinW 4.0 -MinH 2.0 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'EARTH_BLOCK')
  $isz = Get-NodeSize -Kind 'round' -W $invisW -Lines $inv -Pt 11 -Tag 'F1.inv.gate'
  $ih = $isz[1]
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.gate')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '闸门 EARTH_BLOCK（§4.2）：',
    '线段 P(u)=p+u(q−p) 代入 WGS84',
    '椭球方程 Au²+Bu+C=0；',
    '判别式<0 → 可见（不再查端点）；',
    '判别式≥0 先查端点内部',
    '（椭球度量 < 1−1e-12 → 遮挡），',
    '再看根 ∈ (1e-10, 1−1e-10) → 遮挡；',
    '紧贴端点的擦边根放行',
    '空间口径：相切=遮挡、有端点检查；',
    '弹道口径：相切=可见、根容差 1e-9、',
    '无端点检查（两口径归属相反）') -Pt 11 -W $noteW -Tag 'F1.n1' -NoteX $noteX)
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行3：① 距离
  $dl = @('① 距离：最近 ≤ d ≤ 最远？', '（闭区间；最远 0 不限）')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.6 -MinH 2.0 -MaxW 6.6 -Tag 'F1.d1'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.d1' -MinW 4.6 -MinH 2.0 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'DISTANCE')
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.d1')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行4：② 太阳回避
  $dl = @('② 太阳回避：G>0 且观测星非本影', '且 θ ≤ G ？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.6 -MinH 2.0 -MaxW 6.6 -Tag 'F1.d2'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.d2' -MinW 4.6 -MinH 2.0 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'SUN_AVOIDANCE')
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.d2')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '判定式（§4.4）：',
    '放行 ⇔ ¬(G>0 ∧ 观测星状态≠UMBRA ∧ θ≤G)',
    'θ=arccos(clamp(U·S))，S 为太阳单位方向',
    'θ>G 严格：θ=G 拒绝；G=0 关闭回避',
    '本影豁免：观测星处于 UMBRA 时不执行',
    '豁免主体是观测星（保护相机）不是目标',
    '仅本影豁免，半影与光照照常执行（§8.2）') -Pt 11 -W $noteW -Tag 'F1.n2' -NoteX $noteX)
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行5：③ 俯仰
  $dl = @('③ 俯仰：下限 ≤ E ≤ 上限？', '（闭区间，先俯仰后方位）')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.6 -MinH 2.0 -MaxW 6.6 -Tag 'F1.d3a'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.d3a' -MinW 4.6 -MinH 2.0 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'ELEVATION_WINDOW')
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.d3a')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行6：③ 方位
  $dl = @('③ 方位（后方位）：', '0 < ((λ−min) mod 360)', '≤ ((max−min) mod 360) ？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.4 -MinH 2.2 -MaxW 6.6 -Tag 'F1.d3b'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.d3b' -MinW 4.4 -MinH 2.2 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'AZIMUTH_WINDOW')
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.d3b')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '左开右闭，floorMod360 恒非负，',
    '支持跨 0° 环绕（§4.5 唯一判定式）；',
    '方位恰等于下限不可见、恰等于上限可见；',
    '330→30 判 (330,360]∪(0,30]；',
    '归一化后下限=上限（零宽/全周歧义）',
    '构造时拒绝；同时越界归因俯仰') -Pt 11 -W $noteW -Tag 'F1.n3' -NoteX $noteX)
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行7：④ 角速度
  $dl = @('④ 速度有效且 ω < L ？', '（严格小于，ω=L 拒绝）')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.6 -MinH 2.0 -MaxW 6.6 -Tag 'F1.d4'
  $dh = $sz[1]; $dw = $sz[0]; $cy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F1.d4' -MinW 4.6 -MinH 2.0 -MaxW 6.6)
  Add-BranchLabel -Page $Page -Cx ($mainX + 0.34) -Cy ($cy - $dh / 2 - 0.26) -Txt '否'
  $inv = @('不可见', 'RATE_LIMIT')
  [void](New-Node -Page $Page -Kind 'round' -Cx $invisX -Cy $cy -W $invisW -Lines $inv -Pt 11 -Fill $COL.invisFill -LineColor $COL.invisLine -Tag 'F1.inv.d4')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $cy, ($invisX - $invisW / 2), $cy)))
  Add-BranchLabel -Page $Page -Cx (($mainX + $dw / 2 + $invisX - $invisW / 2) / 2) -Cy ($cy + 0.24) -Txt '是'
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    'ω = ‖r×v‖ / ‖r‖² · 180/π（°/s，矢量法逐点独立可判）',
    'L = 每卫星每标准载荷配置的最大视线跟踪角速度',
    '（页面字段 angleRateDegPerSec，§4.6）；',
    '速度有效性：目标/观测星惯性速度缺失或含非有限分量',
    '→ 不可见并标注原因；',
    '链差异：空间窗口链/单时刻验证链在姿态窗后拒、',
    '弹道标准链在距离后即拒（§1.2）') -Pt 11 -W $noteW -Tag 'F1.n4' -NoteX $noteX)
  $prevBot = $script:CURY - $dh
  $script:CURY -= $dh + $gap

  # 行8：可见输出
  $lines = @('可见', '输出（§4.8）：d、α=E+90°、λ、E、θ、ω、visible、', 'firstFailedCondition（按 §1.2 顺序归因）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F1.end'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F1.end')
  $endCy = $cy
  $script:CURY -= $h + $gap

  # 右栏侧支两块（虚线框）
  $s1cy = Place-Note -Page $Page -RowCy ($script:NCur - 1.0) -NoteX $noteX -Lines @(
    '兼容分支（§1.2 末）：对地“天底全锥角”',
    '单一角度走专用分支：在距离与太阳回避',
    '（含本影豁免）之后，按天底全锥角的一半',
    '判定视线是否在锥内；',
    '不判姿态窗口与视线角速度；',
    '标准载荷不走此分支；',
    '仅单一全锥角入口遮挡用 R=6371008.8 m',
    '球体最近点判据（§4.2 末）') -Pt 11 -W $noteW -Tag 'F1.s1' -Dashed
  $s2cy = Place-Note -Page $Page -RowCy ($script:NCur - 1.0) -NoteX $noteX -Lines @(
    '链差异注记（§1.2）：三条实现链',
    '（空间窗口链 / 单时刻验证链 / 弹道标准链）',
    '只影响“首个未满足条件”的归因：',
    '速度有效性位置分别为姿态窗后、',
    '同左（与角速度一并归因 RATE_LIMIT）、',
    '距离之后太阳回避之前；',
    '布尔结果为同一合取，可见与否一致') -Pt 11 -W $noteW -Tag 'F1.s2' -Dashed

  Finish-Chart -Doc $Doc -Page $Page -Name 'F1-可见性判定主流程' -PageW 15.4 `
    -Title 'F1 可见性判定主流程' `
    -Subtitle '对应《可见窗口算法说明（2026-12-28）》第 4 章（判定顺序与归因同 §1.2）· 不满足即返回，不把后续条件算完' `
    -SourceLine '依据：《可见窗口算法说明（2026-12-28）》§1.2、§4.1–4.8 · GRA02 Visio 绘制（2026-12-28）'
}

# =====================================================================
# F2 下传规划与窗口归一化（§5.1–5.6）
# =====================================================================
function Draw-F2 {
  param($Visio)
  $Doc = $Visio.Documents.Add('')
  $Page = $Doc.Pages.Item(1)
  Init-BB
  $script:NCur = 0.0
  $script:CURY = 0.0
  $mainX = 4.2; $valX = 10.7
  $mainW = 6.8; $valW = 5.6
  $gap = 0.5
  $prevBot = -1.0

  # 行1：输入
  $lines = @('输入（§5.1/§5.3）：', '站址经度/纬度/高程 → ECEF；卫星 TEME → GMST 旋转 → ECEF', '时段与扫描参数：粗选缺省 60 s、精选 1 s、最小关注事件缺省 30 s')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.start'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F2.start')
  $startCy = $cy; $startH = $h
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 侧支 validate-window（右栏，自输入框引出）
  $v1Lines = @(
    '侧支 validate-window（§5.5）：自选时段校验',
    '保护外扩：起点前移 ⌈preGuard/粗选步长⌉×粗选步长',
    '终点后移 ⌈postGuard/粗选步长⌉×粗选步长',
    '（向上取整对齐粗选网格；粗选步长非法按 1 s 计）')
  $sz1 = Get-NodeSize -Kind 'rect' -W $valW -Lines $v1Lines -Pt 12 -Tag 'F2.v1'
  $v1h = $sz1[1]; $v1cy = $startCy - 1.35
  [void](New-Node -Page $Page -Kind 'side' -Cx $valX -Cy $v1cy -W $valW -Lines $v1Lines -Pt 12 -Fill $COL.sideFill -LineColor $COL.sideLine -Tag 'F2.v1' -Dashed)
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $mainW / 2), ($startCy - 0.35), $valX, ($startCy - 0.35), $valX, ($v1cy + $v1h / 2))) -Dashed)
  [void](New-Label -Page $Page -Cx (($mainX + $mainW / 2 + $valX) / 2) -Cy ($startCy - 0.35 + 0.26) -Text '自选时段校验' -Pt 10.5 -ColorHex $COL.sideLine)

  # 行2：谓词① 站点仰角
  $lines = @('谓词① 站点仰角（§5.1）：E=atan2(up, √(east²+north²))', '最低 ≤ E ≤ 最高（闭区间，最高 ≤0 不限上限；缺省 10°/90°）', '“最小观测角”半角换算：保存 10° → 按 ≥5° 判定（≤0 原值）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.elev'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.elev')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行3：谓词② 光照要求
  $lines = @('谓词② 光照要求（§5.2）：ANY 不限 / SUNLIT 光照 / SHADOW 本影', 'SHADOW 用圆柱影二态模型（§8.3，无半影状态）', '下传主线不带载荷约束，只用“仰角 + 光照”')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.light'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.light')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行4：扫描出窗
  $lines = @('扫描出窗（§5.3，共用 §6.1 机制，布尔可见性）：', '粗选 60 s → 精选 1 s → 同态合并', '窗口终点 = 末个可见采样点（布尔扫描语义）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.scan'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.scan')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行5：归一化标题
  $lines = @('窗口归一化固定顺序 4 步（§5.4）：顺序影响结果，不可调换')
  $sz = Get-NodeSize -Kind 'labelbox' -W $mainW -Lines $lines -Pt 12.5 -Tag 'F2.hdr'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  $hb = New-Node -Page $Page -Kind 'labelbox' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 12.5 -Fill 'RGB(255,255,255)' -LineColor 'RGB(255,255,255)' -Tag 'F2.hdr'
  $hb[0].Cells('Char.Color').FormulaU = $COL.hdr
  $hb[0].Cells('Char.Style').FormulaU = '1'
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + 0.42

  # 行6：① 状态型前保护
  $lines = @('① 状态型前保护：仅 SUNLIT/SHADOW 且 preGuard > 0', '从窗口起点按精选步长向前回看最多一个前保护周期', '（earliest = 窗口起点 − preGuard），遇不合格光照即停', 'effectiveStart = max(状态进入 + preGuard, 窗口起点)', 'effectiveStart ≥ 窗口终点 → 丢弃（ANY 不执行此步）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.st1'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.st1')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行7：② 排序归并
  $lines = @('② 排序并按允许断链归并：按起点排序', '相邻窗口间隔 ≤ allowedGapSec 即合并为一条（取 max 终点）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.st2'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.st2')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行8：③ 扣保护
  $lines = @('③ 扣前保护与后保护：', '起点加前保护（仅 ANY 在此扣减，非 ANY 已在①处理为 0）', '终点减后保护；扣完无正时长 → 丢弃（先归并再扣减）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.st3'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.st3')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行9：④ 瞬时段过滤
  $lines = @('④ 瞬时段过滤：时长 < 30 s 的窗口丢弃', '仅“配置了前保护且光照要求非 ANY”时生效（ANY 不执行）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.st4'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.st4')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行10：输出覆盖窗口
  $lines = @('输出：覆盖窗口', '参数缺省（§5.4 表）：preGuard 300 s / postGuard 0 s / allowedGapSec 0 s')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.out'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F2.out')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行11：多链路覆盖归并
  $lines = @('多链路覆盖归并（§5.6）：全部链路窗口压平，按（起点,终点）排序', 'next.start ≤ current.end（含相等，首尾相接）→ 并入并取 max 终点', '否则新开一段；间隔哪怕 1 毫秒也保留为两条', '每段记录去重后的贡献链路')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.merge'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F2.merge')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行12：结束
  $lines = @('输出：任务覆盖窗口（含各段贡献链路）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F2.end'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F2.end')
  $script:CURY -= $h + $gap

  # 右栏 validate 后续
  $v2Lines = @('用外扩时段执行一次完整的下传规划（同主链）')
  $sz2 = Get-NodeSize -Kind 'rect' -W $valW -Lines $v2Lines -Pt 12 -Tag 'F2.v2'
  $v2h = $sz2[1]; $v2cy = $v1cy - $v1h / 2 - 0.5 - $v2h / 2
  [void](New-Node -Page $Page -Kind 'side' -Cx $valX -Cy $v2cy -W $valW -Lines $v2Lines -Pt 12 -Fill $COL.sideFill -LineColor $COL.sideLine -Tag 'F2.v2' -Dashed)
  [void](New-Arrow -Page $Page -Pts ([double[]]@($valX, ($v1cy - $v1h / 2), $valX, ($v2cy + $v2h / 2))))
  $v3Lines = @('闭区间包含判定：存在覆盖窗 [s,e]', '使 s ≤ 请求起点 且 e ≥ 请求终点 → satisfied=true', '不把含断链的总包络当作连续覆盖')
  $sz3 = Get-NodeSize -Kind 'rect' -W $valW -Lines $v3Lines -Pt 12 -Tag 'F2.v3'
  $v3h = $sz3[1]; $v3cy = $v2cy - $v2h / 2 - 0.5 - $v3h / 2
  [void](New-Node -Page $Page -Kind 'side' -Cx $valX -Cy $v3cy -W $valW -Lines $v3Lines -Pt 12 -Fill $COL.sideFill -LineColor $COL.sideLine -Tag 'F2.v3' -Dashed)
  [void](New-Arrow -Page $Page -Pts ([double[]]@($valX, ($v2cy - $v2h / 2), $valX, ($v3cy + $v3h / 2))))
  $v4Lines = @('语义要点：外扩量与保护扣除量正好相抵', '覆盖窗起点=可见弧起点+preGuard、终点=可见弧终点−postGuard', '响应中的窗口明细全部落在所选时段之内')
  $sz4 = Get-NodeSize -Kind 'rect' -W $valW -Lines $v4Lines -Pt 11 -Tag 'F2.v4'
  $v4h = $sz4[1]; $v4cy = $v3cy - $v3h / 2 - 0.5 - $v4h / 2
  [void](New-Node -Page $Page -Kind 'note' -Cx $valX -Cy $v4cy -W $valW -Lines $v4Lines -Pt 11 -Fill $COL.noteFill -LineColor $COL.noteLine -Tag 'F2.v4')

  Finish-Chart -Doc $Doc -Page $Page -Name 'F2-下传规划与窗口归一化' -PageW 14.0 `
    -Title 'F2 下传规划与窗口归一化' `
    -Subtitle '对应《可见窗口算法说明（2026-12-28）》§5.1 站点几何 · §5.2 谓词顺序与光照 · §5.3 扫描参数 · §5.4 归一化 · §5.5 validate-window · §5.6 多链路归并' `
    -SourceLine '依据：《可见窗口算法说明（2026-12-28）》§5.1–5.7、§8.3、§9.4 · GRA02 Visio 绘制（2026-12-28）'
}

# =====================================================================
# F3 窗口搜索与 best 选取（§6.1–6.3）
# =====================================================================
function Draw-F3 {
  param($Visio)
  $Doc = $Visio.Documents.Add('')
  $Page = $Doc.Pages.Item(1)
  Init-BB
  $script:NCur = 0.0
  $script:CURY = 0.0
  $mainX = 5.0
  $mainW = 6.8
  $gap = 0.44
  $prevBot = -1.0

  # A 段标题
  $lines = @('A. 窗口扫描机制（§6.1）：粗选 / 状态变化精选 / 探针 / 收尾')
  $sz = Get-NodeSize -Kind 'labelbox' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.hdrA'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $hb = New-Node -Page $Page -Kind 'labelbox' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill 'RGB(255,255,255)' -LineColor 'RGB(255,255,255)' -Tag 'F3.hdrA'
  $hb[0].Cells('Char.Color').FormulaU = $COL.hdr
  $hb[0].Cells('Char.Style').FormulaU = '1'
  $script:CURY -= $h + 0.42

  # 行1：粗选
  $lines = @('粗选：整数纳秒网格，粗选步长缺省 60 s', '起点算初始状态（§6.1）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.start'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F3.start')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行2：状态签名
  $lines = @('状态签名：目标观测 = 不可见 / 可见+（观测星光照, 目标光照）；', '下传 = 布尔可见性（§5.3）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.sig'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.sig')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行3：菱形 相邻状态不同？
  $dl = @('相邻粗选点', '状态不同？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 3.6 -MinH 2.0 -MaxW 6.6 -Tag 'F3.d1'
  $dh = $sz[1]; $dw = $sz[0]; $diaCy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $diaCy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F3.d1' -MinW 3.6 -MinH 2.0 -MaxW 6.6)
  $script:CURY -= $dh + $gap

  # 行4：L/R 分支
  $lLines = @('状态变化区间精选', '按精选步长（缺省 1 s）逐点重扫', '切换时刻 = 首个新状态采样点', '前一状态区间以该点为终点')
  $rLines = @('端点相同也探内部', '先试区间中点、再递归左右子区间中点', '共 2^depth−1 个探针', '任一探针异态 → 整个粗选区间逐秒精选')
  $lW = 4.4; $rW = 4.4
  $lCx = 2.6; $rCx = 8.0
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F3.L1'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F3.R1'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.L1')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.R1')
  $lTop = $lCy - $szL[1] / 2 + $szL[1] / 2; $lTop = $lCy + $szL[1] / 2; $rTop = $rCy + $szR[1] / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX - $dw / 2), $diaCy, $lCx, $diaCy, $lCx, $lTop)))
  Add-BranchLabel -Page $Page -Cx ((($mainX - $dw / 2) + $lCx) / 2) -Cy ($diaCy + 0.24) -Txt '是'
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $diaCy, $rCx, $diaCy, $rCx, $rTop)))
  Add-BranchLabel -Page $Page -Cx ((($mainX + $dw / 2) + $rCx) / 2) -Cy ($diaCy + 0.24) -Txt '否'
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行5：自适应探针深度
  $lines = @('自适应探针深度（§6.1 公式）：', '粗选步长逐次折半至 ≤ 最小关注事件，折半次数即深度', '深度 > 16 抛“最小关注事件时长过小，扫描采样预算超限”', '例：60/10 → 深度 3（探针 30/15/7.5 s 共 7 个）；30/30 → 深度 0')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.depth'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $ym = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym, $mainX, $ym, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym, $mainX, $ym)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.depth')
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '最小关注事件不是窗口过滤阈值：',
    '只决定探针深度；下传缺省 30 s、',
    '目标观测 10 s（§5.3）；',
    '扫描输出不按时长过滤') -Pt 11 -W 4.2 -Tag 'F3.nDepth' -NoteX 11.9)
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行6：收尾
  $lines = @('收尾（§6.1）：末尾补 [最后起点, 时段终点]', '不可见区间不输出；同态首尾相接就地合并')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.tail'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.tail')
  $tailBot = $script:CURY - $h; $tailCy = $cy; $tailH = $h
  $script:CURY -= $h + $gap

  # 行7：终点语义 L/R（自收尾扇出，向下汇入注记）
  $lLines = @('终点语义·状态签名扫描（目标观测）', '窗口终点 = 首个异状态采样点', '或时段终点')
  $rLines = @('终点语义·布尔扫描（下传）', '可见区间终点 < 时段终点 → 窗口终点 = 区间终点 − 精选步长', '（末个可见精选采样点）；否则 = 区间终点', '终点 ≤ 起点 → 窗口丢弃')
  $lW = 4.6; $rW = 5.8
  $lCx = 2.7; $rCx = 8.4
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F3.endL'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F3.endR'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  $fm = ($tailBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $tailBot, $mainX, $fm, $lCx, $fm, $lCx, ($lCy + $szL[1] / 2))))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $tailBot, $mainX, $fm, $rCx, $fm, $rCx, ($rCy + $szR[1] / 2))))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.endL')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.endR')
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行8：边界注记
  $lines = @('边界注记（§6.1 末）：窗口边界落在 1 s 精选栅格上，无插值、无求根', '完全落在探针点之间、持续 ≤ 探针间隔（60 s 粗选时最深 7.5 s）', '的短窗可能漏检——固有探测边界，非过滤行为')
  $sz = Get-NodeSize -Kind 'note' -W $mainW -Lines $lines -Pt 12 -Tag 'F3.note1'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $ym2 = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym2, $mainX, $ym2, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym2, $mainX, $ym2)))
  [void](New-Node -Page $Page -Kind 'note' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 12 -Fill $COL.noteFill -LineColor $COL.noteLine -Tag 'F3.note1')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap + 0.25

  # B 段标题
  $lines = @('B. 空间搜索：候选偏移与 best 选取（§6.3）')
  $sz = Get-NodeSize -Kind 'labelbox' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.hdrB'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  $hb = New-Node -Page $Page -Kind 'labelbox' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill 'RGB(255,255,255)' -LineColor 'RGB(255,255,255)' -Tag 'F3.hdrB'
  $hb[0].Cells('Char.Color').FormulaU = $COL.hdr
  $hb[0].Cells('Char.Style').FormulaU = '1'
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + 0.42

  # 行9：候选循环
  $lines = @('候选循环：offset_i = startOffset + step·i，次数 ∈ [1, 361]', '第 i 候选调用平移后 [start+δ_i, end+δ_i] 的空间规划——轨道不动')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.cand'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F3.cand')
  $candCy = $cy
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行10：逐候选扫描
  $lines = @('每候选逐（卫星×载荷×目标）状态签名扫描', '每组累计 visibleDurationSec（秒+纳秒精确累加）', '不同卫星/载荷/目标时间重叠不做并集')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.accum'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.accum')
  $accumCy = $cy
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '单星归一→组合交集→累计验收（§6.2）：',
    '每星对同一目标的窗口先归一化',
    '（0 保护、0 断链）；',
    '按约束成员求时间交集；',
    '交集片段累计 ≥ minDurationSec 整组通过；',
    '中间的真实空档不会伪装成连续',
    '光照组合约束五种预置模式',
    '（ANY / TARGET_SUNLIT / OBSERVER_SHADOW_',
    'TARGET_SUNLIT / BOTH_SHADOW / CUSTOM）',
    '为任务级过滤；独立搜索固定按 ANY 计算') -Pt 11 -W 4.4 -Tag 'F3.n62' -NoteX 11.9)
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行11：菱形 best
  $dl = @('新候选累计 > 当前 best ？', '（严格更大才替换）')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.4 -MinH 2.0 -MaxW 6.6 -Tag 'F3.d2'
  $dh = $sz[1]; $dw = $sz[0]; $diaCy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $diaCy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F3.d2' -MinW 4.4 -MinH 2.0 -MaxW 6.6)
  $script:CURY -= $dh + $gap

  # 行12：是/否分支
  $lLines = @('替换该组 best', '并列保留先算的候选', '两类载荷可各取不同最优偏移')
  $rLines = @('保留先算的 best')
  $lW = 4.2; $rW = 3.4
  $lCx = 2.8; $rCx = 7.9
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F3.bL'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F3.bR'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F3.bL')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F3.bR')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX - $dw / 2), $diaCy, $lCx, $diaCy, $lCx, ($lCy + $szL[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX - $dw / 2) + $lCx) / 2) -Cy ($diaCy + 0.24) -Txt '是'
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $diaCy, $rCx, $diaCy, $rCx, ($rCy + $szR[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX + $dw / 2) + $rCx) / 2) -Cy ($diaCy + 0.24) -Txt '否'
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行13：输出
  $lines = @('输出：各组 best（含 finalVisibleWindow 外包范围，可跨不可见空档）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F3.end'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $ym3 = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym3, $mainX, $ym3, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym3, $mainX, $ym3)))
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F3.end')
  $script:CURY -= $h + $gap

  Finish-Chart -Doc $Doc -Page $Page -Name 'F3-窗口搜索与best选取' -PageW 14.4 `
    -Title 'F3 窗口搜索与 best 选取' `
    -Subtitle '对应《可见窗口算法说明（2026-12-28）》§6.1 粗选/精选/自适应细化 · §6.2 窗口输出 · §6.3 空间搜索候选偏移与 best' `
    -SourceLine '依据：《可见窗口算法说明（2026-12-28）》§6.1–6.3、§5.3 · GRA02 Visio 绘制（2026-12-28）'
}

# =====================================================================
# F4 弹道目标窗口与发射偏移搜索（§7.1–7.5，§6.4–6.5）
# =====================================================================
function Draw-F4 {
  param($Visio)
  $Doc = $Visio.Documents.Add('')
  $Page = $Doc.Pages.Item(1)
  Init-BB
  $script:NCur = 0.0
  $script:CURY = 0.0
  $mainX = 5.0
  $mainW = 7.0
  $gap = 0.5
  $prevBot = -1.0

  # 行1：轨迹解析
  $lines = @('轨迹文件解析（§7.1）：', '.xlsx/.xls/.xlsm 首表转 CSV 或 CSV；跳过空行与表头行')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.parse'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F4.parse')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行2：格式识别
  $lines = @('格式识别：分列 UTC 20 列（前三列整数、年 1900～2200）', '首条有效记录 = 参考历元（不叠加时区偏移）', '斜杠 UTC 18 列：历元取第 2 列，叠加 utcOffsetSec（HTTP 恒 0）', '无有效点抛错；点按 t_sec 排序')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.fmt'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.fmt')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行3：采样
  $lines = @('采样（§6.4）：步长 = 请求值（有限正数，下限 0.001，无上限）', '或 max(0.001, min(1.0, 文件最小行间隔))，缺省 1.0 s', '轨迹点之间按该步长线性插值（末端补到轨迹终点）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.sample'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.sample')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行4：发射偏移语义
  $lines = @('发射偏移语义（§7.2）：候选发射时刻 = 基准发射时刻 + δ_i', '地固轨迹不变；绝对时刻 = 发射 J2000 秒 + 相对秒（随偏移变化）', '按该绝对时刻 rotZ(+GAST) → 逆章动 → 逆岁差 旋转到惯性系', '卫星位置按新绝对时刻外推')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.offset'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.offset')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行5：菱形 载荷口径
  $dl = @('载荷口径？（§7.3）')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 3.8 -MinH 1.8 -MaxW 6.6 -Tag 'F4.d1'
  $dh = $sz[1]; $dw = $sz[0]; $diaCy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $diaCy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F4.d1' -MinW 3.8 -MinH 1.8 -MaxW 6.6)
  $script:CURY -= $dh + $gap

  # 行6：两路判定
  $lLines = @('标准载荷', '走第 4 章同一套判定：', '太阳方向 DE405（J2000 秒→UTC Instant 单向转换）', '观测星本影豁免；WGS84 椭球弹道口径', '无滞回容差')
  $rLines = @('圆锥/环形锥（中文类型 / 简单全锥角入口）', 'θ 自天底量起：inner−tol ≤ θ ≤ outer+tol', '进入容差 1e-9°、退出滞回 1e-6°', '太阳：视线—太阳夹角 < G−1e-9° → 不可见（等号放行）', '不做本影豁免；仅限最大探测距离，无最近距离约束', '单一全锥角入口遮挡：R=6371008.8 m 球体最近点判据（§4.2 末）')
  $lW = 4.8; $rW = 5.8
  $lCx = 2.8; $rCx = 8.9
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F4.Lstd'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F4.Rcone'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.Lstd')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.sideFill -LineColor $COL.sideLine -Tag 'F4.Rcone' -Dashed)
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX - $dw / 2), $diaCy, $lCx, $diaCy, $lCx, ($lCy + $szL[1] / 2))))
  [void](New-Label -Page $Page -Cx ((($mainX - $dw / 2) + $lCx) / 2) -Cy ($diaCy + 0.24) -Text '标准载荷' -Pt 11.5 -ColorHex 'RGB(84,130,53)' -Bold)
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $diaCy, $rCx, $diaCy, $rCx, ($rCy + $szR[1] / 2))))
  [void](New-Label -Page $Page -Cx ((($mainX + $dw / 2) + $rCx) / 2) -Cy ($diaCy + 0.24) -Text '圆锥/环形锥' -Pt 11.5 -ColorHex 'RGB(103,78,167)' -Bold)
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行7：阶段过滤
  $lines = @('阶段过滤状态机（§7.4）：同一遍采样并列多跑一套', '共享边界：锚点阶段（助推/滑翔/再入）含两端，过渡段开区间', '恰等再入开始归再入段；发射前（< −1e-9 s）不属于任何阶段', '海拔门槛：椭球高 + 1e-8 ≥ 最低海拔（恰等门槛满足）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.phase'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $ym = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym, $mainX, $ym, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym, $mainX, $ym)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.phase')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行8：稳定弧段过滤
  $lines = @('稳定弧段过滤（§6.4）：点数 ≥ 2 且 时长+1e-9 ≥ 0.001 s 才保留', '弧段终点 = 末个可见采样点（真实结束在其后一个采样步长以内）', '不跨卫星、跨载荷合并')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.stable'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.stable')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行9：候选循环
  $lines = @('候选循环（§6.5）：offset_i = startOffset + step·i', '缺省 startOffset=−500、step=10、次数 101', '§7.5 算例 361 个候选：−500 ～ +3100 s；单目标逐偏移顺序执行')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.cand'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.cand')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行10：两层 best
  $lines = @('两层 best（§6.5）：域层 = 全体累计可观测时长最大', '严格更大才替换、并列保留首个；逐弧段相加、重叠不相减', 'HTTP 层按载荷类型分组再各自选优（并列保留首偏移）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.best'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F4.best')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行11：算例锚点
  $lines = @('算例锚点（§7.5）：对地最优 +2610 s（发射 08:40:30 UTC）', '累计 1328.9 s = 289.0 + 430.0 + 436.0 + 173.9', '相邻 +2600 / +2620 s = 1314.9 / 1316.9 s 均更小', '默认对空 0 个偏移有窗（俯仰普查全部被拒）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F4.case'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F4.case')
  $script:CURY -= $h + $gap

  Finish-Chart -Doc $Doc -Page $Page -Name 'F4-弹道目标窗口与发射偏移搜索' -PageW 13.6 `
    -Title 'F4 弹道目标窗口与发射偏移搜索' `
    -Subtitle '对应《可见窗口算法说明（2026-12-28）》§7.1 轨迹输入 · §7.2 发射偏移 · §7.3 视场模型 · §7.4 阶段过滤 · §7.5 算例（弧段过滤同 §6.4、候选寻优同 §6.5）' `
    -SourceLine '依据：《可见窗口算法说明（2026-12-28）》§7.1–7.5、§6.4–6.5、§4.2 · GRA02 Visio 绘制（2026-12-28）'
}

# =====================================================================
# F5 光照三态判定与豁免衔接（§8.1–8.4，§4.4）
# =====================================================================
function Draw-F5 {
  param($Visio)
  $Doc = $Visio.Documents.Add('')
  $Page = $Doc.Pages.Item(1)
  Init-BB
  $script:NCur = 0.0
  $script:CURY = 0.0
  $mainX = 5.0
  $mainW = 7.0
  $gap = 0.5
  $prevBot = -1.0

  # 行1：输入
  $lines = @('输入（§8.2）：观测星位置 r 与太阳方向 s（单位向量）', '同一时刻、同一惯性系（同刻同帧）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F5.start'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.startFill -LineColor $COL.startLine -Tag 'F5.start')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行2：DE405
  $lines = @('太阳方向唯一来源 DE405（§8.1）：按 UTC 整秒缓存', '数据目录或 .405 文件缺失直接报错——无解析降级', '（解析式近似不参与生产计算）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F5.de405'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F5.de405')
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行3：中间量
  $lines = @('中间量（§8.2）：n = −r/‖r‖（背向地心单位向量）', 'α = arccos(clamp(s·n))；β = arcsin(min(1, Re/‖r‖))，Re = 6378137 m', 'γ = 16′ = 0.26666…°（太阳视半径）')
  $sz = Get-NodeSize -Kind 'rect' -W $mainW -Lines $lines -Pt 13 -Tag 'F5.mid'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'rect' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F5.mid')
  [void](Place-Note -Page $Page -RowCy $cy -Lines @(
    '两路帧（§8.1）：',
    '空间口径转 TEME（与轨道状态一致）；',
    '弹道（地面目标观测）转 EME2000；',
    '同一 DE405 数据经显式帧转换，',
    'TEME 与 EME2000 表达相差约 0.36°',
    '（纯帧旋转，岁差量级）') -Pt 11 -W 4.0 -Tag 'F5.nframes' -NoteX 11.9)
  $prevBot = $script:CURY - $h
  $script:CURY -= $h + $gap

  # 行4：菱形 β>γ
  $dl = @('β > γ ？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 3.4 -MinH 1.8 -MaxW 6.6 -Tag 'F5.d1'
  $dh = $sz[1]; $dw = $sz[0]; $diaCy = $script:CURY - $dh / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($mainX, $prevBot, $mainX, $script:CURY)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $diaCy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F5.d1' -MinW 3.4 -MinH 1.8 -MaxW 6.6)
  $script:CURY -= $dh + $gap

  # 行5：三态分支
  $lLines = @('近地族（β > γ）', 'α < β−γ → UMBRA', 'β−γ ≤ α ≤ β+γ → PENUMBRA', 'α > β+γ → SUNLIT', '两端等号归半影')
  $rLines = @('深空族（β ≤ γ）', '无 UMBRA；γ−β ≤ α ≤ β+γ → PENUMBRA', 'α > β+γ → SUNLIT', 'α < γ−β → 环食区（输出 SUNLIT，回避照常执行）', 'β=γ>0 归入 β≤γ 分支（半影 0 ≤ α ≤ 2β）', '三态完备、互斥，覆盖 α 全域')
  $lW = 4.9; $rW = 6.0
  $lCx = 2.7; $rCx = 8.7
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F5.Lnear'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F5.Rdeep'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F5.Lnear')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F5.Rdeep')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX - $dw / 2), $diaCy, $lCx, $diaCy, $lCx, ($lCy + $szL[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX - $dw / 2) + $lCx) / 2) -Cy ($diaCy + 0.24) -Txt '是'
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $diaCy, $rCx, $diaCy, $rCx, ($rCy + $szR[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX + $dw / 2) + $rCx) / 2) -Cy ($diaCy + 0.24) -Txt '否'
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行6：菱形 UMBRA?
  $dl = @('观测星状态 = UMBRA ？')
  $sz = Get-NodeSize -Kind 'diamond' -W 0 -Lines $dl -Pt 13 -MinW 4.4 -MinH 1.8 -MaxW 6.6 -Tag 'F5.d2'
  $dh = $sz[1]; $dw = $sz[0]; $dia2Cy = $script:CURY - $dh / 2
  $ym = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym, $mainX, $ym, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym, $mainX, $ym)))
  [void](New-Node -Page $Page -Kind 'diamond' -Cx $mainX -Cy $dia2Cy -W 0 -Lines $dl -Pt 13 -Fill $COL.decFill -LineColor $COL.decLine -Tag 'F5.d2' -MinW 4.4 -MinH 1.8 -MaxW 6.6)
  $script:CURY -= $dh + $gap

  # 行7：豁免分支
  $lLines = @('豁免太阳回避（§4.4 / §8.2）', '仅本影（UMBRA）豁免', '豁免主体是观测星（保护相机），不是目标')
  $rLines = @('照常执行太阳回避', 'PENUMBRA / SUNLIT（含环食区）不豁免', '半影按保守原则照常执行')
  $lW = 4.9; $rW = 4.9
  $lCx = 2.7; $rCx = 7.9
  $szL = Get-NodeSize -Kind 'rect' -W $lW -Lines $lLines -Pt 12 -Tag 'F5.Lexempt'
  $szR = Get-NodeSize -Kind 'rect' -W $rW -Lines $rLines -Pt 12 -Tag 'F5.Rnormal'
  $rowH = [math]::Max($szL[1], $szR[1])
  $lCy = $script:CURY - $rowH / 2; $rCy = $lCy
  [void](New-Node -Page $Page -Kind 'rect' -Cx $lCx -Cy $lCy -W $lW -Lines $lLines -Pt 12 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F5.Lexempt')
  [void](New-Node -Page $Page -Kind 'rect' -Cx $rCx -Cy $rCy -W $rW -Lines $rLines -Pt 12 -Fill $COL.procFill -LineColor $COL.procLine -Tag 'F5.Rnormal')
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX - $dw / 2), $dia2Cy, $lCx, $dia2Cy, $lCx, ($lCy + $szL[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX - $dw / 2) + $lCx) / 2) -Cy ($dia2Cy + 0.24) -Txt '是'
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $dw / 2), $dia2Cy, $rCx, $dia2Cy, $rCx, ($rCy + $szR[1] / 2))))
  Add-BranchLabel -Page $Page -Cx ((($mainX + $dw / 2) + $rCx) / 2) -Cy ($dia2Cy + 0.24) -Txt '否'
  $rowBot = $script:CURY - $rowH
  $script:CURY -= $rowH + $gap

  # 行8：三态输出
  $lines = @('三态输出：UMBRA / PENUMBRA / SUNLIT（环食区记 SUNLIT）', '用于可见性判定豁免、状态签名与光照组合约束（§8.4）')
  $sz = Get-NodeSize -Kind 'round' -W $mainW -Lines $lines -Pt 13 -Tag 'F5.end'
  $h = $sz[1]; $cy = $script:CURY - $h / 2
  $ym2 = ($rowBot + $script:CURY) / 2
  [void](New-Arrow -Page $Page -Pts ([double[]]@($lCx, ($lCy - $szL[1] / 2), $lCx, $ym2, $mainX, $ym2, $mainX, $script:CURY)))
  [void](New-Arrow -Page $Page -Pts ([double[]]@($rCx, ($rCy - $szR[1] / 2), $rCx, $ym2, $mainX, $ym2)))
  [void](New-Node -Page $Page -Kind 'round' -Cx $mainX -Cy $cy -W $mainW -Lines $lines -Pt 13 -Fill $COL.outFill -LineColor $COL.outLine -Tag 'F5.end')
  $endCy = $cy; $endH = $h
  $script:CURY -= $h + $gap

  # 侧框：下传域圆柱影二态（右下）
  $cLines = @(
    '下传域：圆柱影二态模型（§8.3）',
    '沿卫星位置太阳正向射线与 WGS84 椭球求交：',
    '任一根 ≥ 0 → UMBRA，否则 SUNLIT',
    '无半影状态；SHADOW → 本影，半影不并入',
    '与载荷判定域三态模型是两套独立口径，互不混用')
  $szC = Get-NodeSize -Kind 'side' -W 6.2 -Lines $cLines -Pt 11.5 -Tag 'F5.cyl'
  $ch = $szC[1]
  $cCx = 10.2
  $cCy = ($endCy - $endH / 2) - 0.55 - $ch / 2
  [void](New-Node -Page $Page -Kind 'side' -Cx $cCx -Cy $cCy -W 6.2 -Lines $cLines -Pt 11.5 -Fill $COL.sideFill -LineColor $COL.sideLine -Tag 'F5.cyl' -Dashed)
  [void](New-Arrow -Page $Page -Pts ([double[]]@(($mainX + $mainW / 2), $endCy, $cCx, $endCy, $cCx, ($cCy + $ch / 2))) -Dashed)
  [void](New-Label -Page $Page -Cx (($mainX + $mainW / 2 + $cCx) / 2) -Cy ($endCy + 0.24) -Text '下传域' -Pt 10.5 -ColorHex $COL.sideLine)

  Finish-Chart -Doc $Doc -Page $Page -Name 'F5-光照三态判定与豁免衔接' -PageW 14.0 `
    -Title 'F5 光照三态判定与豁免衔接' `
    -Subtitle '对应《可见窗口算法说明（2026-12-28）》§8.1 DE405 来源 · §8.2 球面三态 · §8.3 下传圆柱影 · §8.4 使用位置（豁免政策同 §4.4）' `
    -SourceLine '依据：《可见窗口算法说明（2026-12-28）》§8.1–8.4、§4.4 · GRA02 Visio 绘制（2026-12-28）'
}

# =====================================================================
# 主流程：每图独立 Visio 会话
# =====================================================================
foreach ($c in $Charts) {
  Write-Output ('=== 绘制 ' + $c + ' ===')
  $visio = New-Object -ComObject Visio.Application
  $visio.Visible = $false
  $visio.AlertResponse = 1
  try {
    switch ($c) {
      'F1' { Draw-F1 -Visio $visio }
      'F2' { Draw-F2 -Visio $visio }
      'F3' { Draw-F3 -Visio $visio }
      'F4' { Draw-F4 -Visio $visio }
      'F5' { Draw-F5 -Visio $visio }
      default { throw ('未知图号 ' + $c) }
    }
  } finally {
    $visio.Quit()
    [void][System.Runtime.InteropServices.Marshal]::ReleaseComObject($visio)
  }
}

Write-Output '=== 溢出告警 ==='
if ($script:Ovw.Count -eq 0) { Write-Output '（无）' } else { $script:Ovw | ForEach-Object { Write-Output ('  ' + $_) } }

Write-Output '=== VISIO 进程检查（轮询至多 20s） ==='
$gone = $false
for ($i = 0; $i -lt 10; $i++) {
  Start-Sleep -Seconds 2
  $tl = & tasklist 2>$null | Select-String -Pattern 'VISIO' -SimpleMatch
  if (-not $tl) { $gone = $true; break }
}
if ($gone) { Write-Output '无 VISIO.EXE 残留' } else { & tasklist | Select-String -Pattern 'VISIO' -SimpleMatch | ForEach-Object { Write-Output $_.ToString() } }
