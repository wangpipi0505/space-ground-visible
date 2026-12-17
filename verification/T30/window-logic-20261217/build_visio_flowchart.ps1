# 用本机 Microsoft Visio 生成《空间目标与地面目标可见窗口计算逻辑》的两幅算法流程图。
# 产物：docs/diagrams/visible-window-algorithm-flow.vsdx、图1/图2 PNG。
# 仅绘制文档图表，不修改产品代码；坐标单位均为英寸，页面为 A4 横向。
param(
    [string]$OutputDirectory = (Join-Path (Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))) 'docs\diagrams')
)

$ErrorActionPreference = 'Stop'
$OutputDirectory = [System.IO.Path]::GetFullPath($OutputDirectory)
[void][System.IO.Directory]::CreateDirectory($OutputDirectory)

# 版式颜色：深色用于标题和图例，浅色用于流程节点；正文用深蓝灰，避免纯黑过重。
$ink = 'RGB(20,37,55)'
$muted = 'RGB(83,103,120)'
$grid = 'RGB(214,225,233)'
$paper = 'RGB(250,252,253)'
$white = 'RGB(255,255,255)'
$startFill = 'RGB(232,241,247)'
$startLine = 'RGB(36,79,109)'

$space = 'RGB(29,78,216)'
$spaceDark = 'RGB(30,64,175)'
$spaceFill = 'RGB(239,246,255)'
$spaceLine = 'RGB(96,165,250)'

$ground = 'RGB(180,83,9)'
$groundDark = 'RGB(146,64,14)'
$groundFill = 'RGB(255,248,235)'
$groundLine = 'RGB(245,158,11)'

$station = 'RGB(15,118,110)'
$stationDark = 'RGB(17,94,89)'
$stationFill = 'RGB(236,254,250)'
$stationLine = 'RGB(45,212,191)'

$reject = 'RGB(180,35,24)'
$rejectFill = 'RGB(254,242,240)'
$rejectLine = 'RGB(248,113,113)'
$pass = 'RGB(6,118,71)'
$passFill = 'RGB(232,248,239)'
$passLine = 'RGB(52,211,153)'

$fontName = 'Microsoft YaHei'
$script:Visio = $null
$script:Doc = $null
$script:Stencil = $null

function Set-Cell {
    param([Parameter(Mandatory=$true)]$Shape, [Parameter(Mandatory=$true)][string]$Cell, [Parameter(Mandatory=$true)][string]$Formula)
    $Shape.CellsU($Cell).FormulaU = $Formula
}

function Set-TextStyle {
    param([Parameter(Mandatory=$true)]$Shape, [double]$Size, [string]$Color = $ink, [int]$Bold = 0, [int]$Align = 1, [int]$VAlign = 1)
    Set-Cell $Shape 'Char.Font' ('FONT("' + $fontName + '")')
    Set-Cell $Shape 'Char.AsianFont' ('FONT("' + $fontName + '")')
    Set-Cell $Shape 'Char.Size' ("$Size pt")
    Set-Cell $Shape 'Char.Color' $Color
    Set-Cell $Shape 'Char.Style' "$Bold"
    Set-Cell $Shape 'Para.HorzAlign' "$Align"
    Set-Cell $Shape 'VerticalAlign' "$VAlign"
    Set-Cell $Shape 'LeftMargin' '0.07 in'
    Set-Cell $Shape 'RightMargin' '0.07 in'
    Set-Cell $Shape 'TopMargin' '0.025 in'
    Set-Cell $Shape 'BottomMargin' '0.025 in'
}

function New-Box {
    param(
        [Parameter(Mandatory=$true)]$Page,
        [double]$Cx, [double]$Cy, [double]$Width, [double]$Height,
        [string]$Text = '',
        [string]$Fill = $white, [string]$Line = $grid, [string]$TextColor = $ink,
        [double]$FontSize = 12.5, [double]$Rounding = 0.08,
        [int]$Bold = 0, [int]$Align = 1,
        [double]$LineWeight = 1.0
    )
    $shape = $Page.DrawRectangle(($Cx - $Width / 2.0), ($Cy - $Height / 2.0), ($Cx + $Width / 2.0), ($Cy + $Height / 2.0))
    Set-Cell $shape 'FillPattern' '1'
    Set-Cell $shape 'FillForegnd' $Fill
    Set-Cell $shape 'LinePattern' '1'
    Set-Cell $shape 'LineColor' $Line
    Set-Cell $shape 'LineWeight' ("$LineWeight pt")
    Set-Cell $shape 'ShapeShdwShow' '0'
    if ($Rounding -gt 0.0) { Set-Cell $shape 'Rounding' ("$Rounding in") }
    if ($Text.Length -gt 0) { $shape.Text = $Text }
    Set-TextStyle -Shape $shape -Size $FontSize -Color $TextColor -Bold $Bold -Align $Align
    return $shape
}

function New-TransparentText {
    param(
        [Parameter(Mandatory=$true)]$Page,
        [double]$Cx, [double]$Cy, [double]$Width, [double]$Height,
        [Parameter(Mandatory=$true)][string]$Text,
        [double]$FontSize = 11.0, [string]$TextColor = $ink, [int]$Bold = 0, [int]$Align = 0
    )
    $shape = $Page.DrawRectangle(($Cx - $Width / 2.0), ($Cy - $Height / 2.0), ($Cx + $Width / 2.0), ($Cy + $Height / 2.0))
    Set-Cell $shape 'FillPattern' '0'
    Set-Cell $shape 'LinePattern' '0'
    Set-Cell $shape 'ShapeShdwShow' '0'
    $shape.Text = $Text
    Set-TextStyle -Shape $shape -Size $FontSize -Color $TextColor -Bold $Bold -Align $Align
    return $shape
}

function New-Arrow {
    param(
        [Parameter(Mandatory=$true)]$Page,
        [double]$X1, [double]$Y1, [double]$X2, [double]$Y2,
        [string]$Color = $muted, [double]$Weight = 1.25
    )
    $shape = $Page.DrawLine($X1, $Y1, $X2, $Y2)
    Set-Cell $shape 'LineColor' $Color
    Set-Cell $shape 'LineWeight' ("$Weight pt")
    Set-Cell $shape 'BeginArrow' '0'
    Set-Cell $shape 'EndArrow' '4'
    Set-Cell $shape 'ShapeShdwShow' '0'
    return $shape
}

function New-Diamond {
    param(
        [Parameter(Mandatory=$true)]$Page,
        [double]$Cx, [double]$Cy, [double]$Width, [double]$Height,
        [Parameter(Mandatory=$true)][string]$Text,
        [double]$FontSize = 12.5,
        [string]$Fill = $white, [string]$Line = $startLine
    )
    $shape = $Page.Drop($script:Stencil.Masters.ItemU('Decision'), $Cx, $Cy)
    Set-Cell $shape 'Width' ("$Width in")
    Set-Cell $shape 'Height' ("$Height in")
    Set-Cell $shape 'PinX' ("$Cx in")
    Set-Cell $shape 'PinY' ("$Cy in")
    Set-Cell $shape 'FillPattern' '1'
    Set-Cell $shape 'FillForegnd' $Fill
    Set-Cell $shape 'LinePattern' '1'
    Set-Cell $shape 'LineColor' $Line
    Set-Cell $shape 'LineWeight' '1.3 pt'
    Set-Cell $shape 'ShapeShdwShow' '0'
    $shape.Text = $Text
    Set-TextStyle -Shape $shape -Size $FontSize -Color $ink -Bold 0 -Align 1
    return $shape
}

function Initialize-Page {
    param([Parameter(Mandatory=$true)]$Page, [string]$Name)
    $Page.Name = $Name
    Set-Cell $Page.PageSheet 'PageWidth' '297 mm'
    Set-Cell $Page.PageSheet 'PageHeight' '210 mm'
    Set-Cell $Page.PageSheet 'PrintPageOrientation' '2'
    # 页面首层浅色底板让缩略图也有完整边界；其余形状都绘在底板上方。
    $back = $Page.DrawRectangle(0.0, 0.0, 11.692913, 8.267717)
    Set-Cell $back 'FillPattern' '1'
    Set-Cell $back 'FillForegnd' $paper
    Set-Cell $back 'LinePattern' '0'
    Set-Cell $back 'ShapeShdwShow' '0'
}

try {
    $script:Visio = New-Object -ComObject Visio.Application
    $script:Visio.Visible = $false
    $script:Visio.AlertResponse = 7
    $script:Visio.ScreenUpdating = $false
    $script:Visio.EventsEnabled = $false

    $stencilPath = 'C:\Program Files\Microsoft Office\root\Office16\Visio Content\2052\BASFLO_M.VSSX'
    $script:Stencil = $script:Visio.Documents.OpenEx($stencilPath, 66)

    $doc = $script:Visio.Documents.Add('')
    $script:Doc = $doc
    $doc.Title = '可见窗口计算算法流程图'
    $doc.Subject = '空间目标、地面目标与地面站可见窗口计算逻辑'
    $doc.Creator = 'space-ground-visible'

    # =====================================================================
    # 图 1：三类目标的总体算法流程（A4 横向）
    # =====================================================================
    $p1 = $doc.Pages.Item(1)
    Initialize-Page -Page $p1 -Name '图1 总体算法流程'

    $title1 = New-TransparentText -Page $p1 -Cx 4.15 -Cy 7.94 -Width 7.35 -Height 0.36 -Text '可见窗口计算算法流程' -FontSize 24 -TextColor $ink -Bold 1
    $sub1 = New-TransparentText -Page $p1 -Cx 4.55 -Cy 7.59 -Width 8.25 -Height 0.26 -Text '目标类型决定轨道 / 轨迹来源、时间扫描与窗口整理路径；单时刻判定见图 2。' -FontSize 10.5 -TextColor $muted
    # 标题右侧的细装饰线，与章节的编辑式排版一致。
    $deco = $p1.DrawLine(8.08, 7.88, 11.25, 7.88)
    Set-Cell $deco 'LineColor' $spaceLine
    Set-Cell $deco 'LineWeight' '2.2 pt'
    Set-Cell $deco 'BeginArrow' '0'
    Set-Cell $deco 'EndArrow' '0'

    $start = New-Box -Page $p1 -Cx 5.845 -Cy 7.16 -Width 5.55 -Height 0.42 -Text '输入任务：目标类型 · 轨道 / 轨迹 / 站址 · 载荷约束 · 观测时段' -Fill $startFill -Line $startLine -TextColor $ink -FontSize 12.4 -Rounding 0.16 -Bold 0 -LineWeight 1.0
    $decision1 = New-Diamond -Page $p1 -Cx 5.845 -Cy 6.51 -Width 2.10 -Height 0.62 -Text '目标类型？' -FontSize 13 -Fill $white -Line $startLine
    New-Arrow -Page $p1 -X1 5.845 -Y1 6.95 -X2 5.845 -Y2 6.82 -Color $muted | Out-Null

    # 三分支汇流线：菱形底 -> 横梁 -> 三列版头。
    $branchY = 6.06
    $colCenters = @(2.10, 5.845, 9.59)
    $colWidth = 3.34
    New-Arrow -Page $p1 -X1 5.845 -Y1 6.20 -X2 5.845 -Y2 $branchY -Color $muted | Out-Null
    $bus = $p1.DrawLine($colCenters[0], $branchY, $colCenters[2], $branchY)
    Set-Cell $bus 'LineColor' $muted
    Set-Cell $bus 'LineWeight' '1.25 pt'
    Set-Cell $bus 'BeginArrow' '0'
    Set-Cell $bus 'EndArrow' '0'

    # 三列色板（由左至右：空间目标 / 地面目标 / 地面站）。
    $lanes = @(
        @{ Name = '空间目标'; Primary = $space; Dark = $spaceDark; Fill = $spaceFill; Line = $spaceLine },
        @{ Name = '地面目标'; Primary = $ground; Dark = $groundDark; Fill = $groundFill; Line = $groundLine },
        @{ Name = '地面站'; Primary = $station; Dark = $stationDark; Fill = $stationFill; Line = $stationLine }
    )

    $headerY = 5.71
    $boxCenters = @(5.05, 4.09, 3.13, 2.17)
    $outputY = 1.37
    $boxHeight = 0.76
    $outputHeight = 0.70
    $headerHeight = 0.38
    $allBoxes = @()

    for ($i = 0; $i -lt 3; $i++) {
        $lane = $lanes[$i]
        $cx = $colCenters[$i]
        # 分支竖线落到版头。
        New-Arrow -Page $p1 -X1 $cx -Y1 $branchY -X2 $cx -Y2 ($headerY + $headerHeight / 2.0) -Color $lane.Primary -Weight 1.55 | Out-Null
        $allBoxes += New-Box -Page $p1 -Cx $cx -Cy $headerY -Width $colWidth -Height $headerHeight -Text $lane.Name -Fill $lane.Primary -Line $lane.Primary -TextColor $white -FontSize 17 -Rounding 0.12 -Bold 1 -LineWeight 1.0
    }

    $spaceSteps = @(
        "六根数：EME2000 + J2 RK4（10 s）`nTLE：SGP4 / SDP4`n统一输出 TEME",
        "粗选 60 s → 自适应探针`n精选 1 s；按光照签名分状态段",
        "单星归一并求多星交集`n按累计时长验收最小时长",
        "候选平移（≤361 个）；按载荷类型`n累计时长，严格更大才更新最优"
    )
    $groundSteps = @(
        "弹道 ECEF 插值并转 J2000`n观测星：二体 / J2 长期`n或 J2 数值 RK4（默认）",
        "逐点判定（默认 1 s）`n按卫星 / 载荷 / 目标维护状态链",
        "稳定过滤：≥2 点且 ≥0.001 s`n可并列计算阶段 / 海拔约束窗口",
        "候选 = 发射偏移`n按载荷类型累计时长，严格更大才选优"
    )
    $stationSteps = @(
        "TEME → ECEF（GMST）`n站点仰角；最低仰角 = 最小观测角 ÷ 2",
        "粗选 30 s → 自适应探针 → 精选 1 s`n状态 = 仰角 + 光照（+ 可选载荷）",
        "非 ANY 先做状态型前保护`n排序并按允许断链归并",
        "扣前 / 后保护；非 ANY 且前保护 > 0`n滤除 <30 s；多链路仅并重叠 / 相接窗口"
    )
    $stepsByLane = @($spaceSteps, $groundSteps, $stationSteps)
    $outputs = @(
        "可见弧段 + 分组最优候选",
        "可见弧段 + 分组最优候选",
        "单链路窗口 → 连续覆盖窗口`n自选时段须被单条窗口完整覆盖"
    )

    for ($i = 0; $i -lt 3; $i++) {
        $lane = $lanes[$i]
        $cx = $colCenters[$i]
        $steps = $stepsByLane[$i]
        for ($j = 0; $j -lt 4; $j++) {
            $b = New-Box -Page $p1 -Cx $cx -Cy $boxCenters[$j] -Width $colWidth -Height $boxHeight -Text $steps[$j] -Fill $lane.Fill -Line $lane.Line -TextColor $ink -FontSize 11.9 -Rounding 0.08 -Bold 0 -LineWeight 1.1
            $allBoxes += $b
            $topOfThis = $boxCenters[$j] + $boxHeight / 2.0
            $bottomOfThis = $boxCenters[$j] - $boxHeight / 2.0
            if ($j -eq 0) {
                New-Arrow -Page $p1 -X1 $cx -Y1 ($headerY - $headerHeight / 2.0) -X2 $cx -Y2 $topOfThis -Color $lane.Primary -Weight 1.25 | Out-Null
            } else {
                New-Arrow -Page $p1 -X1 $cx -Y1 ($boxCenters[$j - 1] - $boxHeight / 2.0) -X2 $cx -Y2 $topOfThis -Color $lane.Primary -Weight 1.25 | Out-Null
            }
        }
        $outShape = New-Box -Page $p1 -Cx $cx -Cy $outputY -Width $colWidth -Height $outputHeight -Text $outputs[$i] -Fill $lane.Dark -Line $lane.Dark -TextColor $white -FontSize 12.3 -Rounding 0.11 -Bold 1 -LineWeight 1.0
        $allBoxes += $outShape
        New-Arrow -Page $p1 -X1 $cx -Y1 ($boxCenters[3] - $boxHeight / 2.0) -X2 $cx -Y2 ($outputY + $outputHeight / 2.0) -Color $lane.Primary -Weight 1.25 | Out-Null
    }

    $foot1 = New-TransparentText -Page $p1 -Cx 5.845 -Cy 0.50 -Width 11.1 -Height 0.46 -Text '注：图中为算法主路径与关键分支，参数、默认值和边界条件以正文为准。' -FontSize 9.8 -TextColor $muted -Align 1

    # =====================================================================
    # 图 2：标准载荷单时刻判定（A4 横向）
    # =====================================================================
    $p2 = $doc.Pages.Add()
    Initialize-Page -Page $p2 -Name '图2 单时刻判定流程'

    $title2 = New-TransparentText -Page $p2 -Cx 4.40 -Cy 7.94 -Width 8.0 -Height 0.36 -Text '单时刻可见判定流程（标准载荷）' -FontSize 24 -TextColor $ink -Bold 1
    $sub2 = New-TransparentText -Page $p2 -Cx 4.83 -Cy 7.59 -Width 8.8 -Height 0.26 -Text '空间目标观测与地面目标观测共用；条件按序短路，任一“否”立即返回不可见。' -FontSize 10.5 -TextColor $muted
    $deco2 = $p2.DrawLine(8.68, 7.88, 11.25, 7.88)
    Set-Cell $deco2 'LineColor' $spaceLine
    Set-Cell $deco2 'LineWeight' '2.2 pt'
    Set-Cell $deco2 'BeginArrow' '0'
    Set-Cell $deco2 'EndArrow' '0'

    $spineX = 5.83
    $dW = 2.86
    $dH = 0.64
    $start2 = New-Box -Page $p2 -Cx $spineX -Cy 7.12 -Width 5.55 -Height 0.36 -Text '输入采样时刻 t：计算观测星、目标（或站点）位置与视线 L' -Fill $startFill -Line $startLine -TextColor $ink -FontSize 11.8 -Rounding 0.13 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p2 -X1 $spineX -Y1 6.94 -X2 $spineX -Y2 6.80 -Color $muted | Out-Null

    $decisionYs = @(6.48, 5.63, 4.78, 3.93, 3.08)
    $decisionTexts = @(
        '① 视线有效且未遮挡？',
        '② 斜距在允许范围内？',
        '③ 太阳回避满足要求？',
        '④ 姿态角在允许窗口内？',
        '⑤ 跟踪角速度不超上限？'
    )
    $detailTexts = @(
        "L = q − p，‖L‖ > 0`nWGS84 椭球：空间相切算遮挡，弹道相切算可见",
        "最近距离 ≤ d ≤ 最远距离（闭区间）`n最远距离为 0 表示不限",
        "α = arccos(U·S) ≥ 太阳回避半角；半角为 0 关闭`n空间目标：观测星本影豁免；地面目标：不豁免",
        "先俯仰、后方位，二者均取闭区间`n俯仰、方位窗口各自成对配置；垂直视线方位按 0° 处理",
        "ω = 夹角(L(t), L(t−Δt)) / Δt ≤ 上限`n空间目标 / 地面站载荷取前一精选步长`n地面目标取上一采样点（首点按 0）"
    )

    # 右侧统一“不可见”出口，五点共用。
    $rejectBox = New-Box -Page $p2 -Cx 9.81 -Cy 4.86 -Width 2.88 -Height 3.96 -Text "任一条件不通过`n`n→ 立即返回不可见`n`n不再检查后续条件" -Fill $rejectFill -Line $rejectLine -TextColor $reject -FontSize 13.0 -Rounding 0.14 -Bold 1 -LineWeight 1.4

    for ($i = 0; $i -lt 5; $i++) {
        $y = $decisionYs[$i]
        $diamond = New-Diamond -Page $p2 -Cx $spineX -Cy $y -Width $dW -Height $dH -Text $decisionTexts[$i] -FontSize 12.2 -Fill $white -Line $startLine
        # 左侧判定口径说明盒。
        $detail = New-Box -Page $p2 -Cx 2.26 -Cy $y -Width 3.66 -Height 0.56 -Text $detailTexts[$i] -Fill ('RGB(247,250,252)') -Line $grid -TextColor $muted -FontSize 9.6 -Rounding 0.06 -Bold 0 -Align 0 -LineWeight 0.75
        # 不通过：从菱形右顶点到右侧统一出口。
        New-Arrow -Page $p2 -X1 ($spineX + $dW / 2.0) -Y1 $y -X2 (9.81 - 2.88 / 2.0) -Y2 $y -Color $reject -Weight 1.15 | Out-Null
        $noLabel = New-TransparentText -Page $p2 -Cx 7.55 -Cy ($y + 0.10) -Width 0.30 -Height 0.20 -Text '否' -FontSize 9.5 -TextColor $reject -Bold 1 -Align 1
        # 通过：下一条判定；最后一条进入“可见”出口。
        if ($i -lt 4) {
            New-Arrow -Page $p2 -X1 $spineX -Y1 ($y - $dH / 2.0) -X2 $spineX -Y2 ($decisionYs[$i + 1] + $dH / 2.0) -Color $pass -Weight 1.25 | Out-Null
            $yesLabel = New-TransparentText -Page $p2 -Cx ($spineX + 0.24) -Cy (($y - $dH / 2.0 + $decisionYs[$i + 1] + $dH / 2.0) / 2.0) -Width 0.30 -Height 0.19 -Text '是' -FontSize 9.5 -TextColor $pass -Bold 1 -Align 1
        }
    }

    $visibleBox = New-Box -Page $p2 -Cx $spineX -Cy 2.36 -Width 3.52 -Height 0.46 -Text '可见：进入时间扫描与窗口整理' -Fill $passFill -Line $passLine -TextColor $pass -FontSize 13.0 -Rounding 0.13 -Bold 1 -LineWeight 1.25
    New-Arrow -Page $p2 -X1 $spineX -Y1 2.76 -X2 $spineX -Y2 2.59 -Color $pass -Weight 1.25 | Out-Null
    $yesLast = New-TransparentText -Page $p2 -Cx ($spineX + 0.24) -Cy 2.68 -Width 0.30 -Height 0.19 -Text '是' -FontSize 9.5 -TextColor $pass -Bold 1 -Align 1

    $footText = @'
注 1：本图仅列标准载荷（GROUND / SPACE）的五项几何与载荷条件；历史圆锥载荷见正文 2.8 节。
注 2：空间目标任务在五项通过后，还须通过任务级“观测星—目标光照组合约束”（缺省 ANY 不限）；该过滤属于任务规划层。
注 3：地面站传统路径只判站点仰角与卫星光照，不套用本图；挂接对地载荷时才复用上述判定。
'@
    $foot2 = New-TransparentText -Page $p2 -Cx 5.845 -Cy 1.01 -Width 10.95 -Height 1.02 -Text $footText.TrimEnd() -FontSize 9.4 -TextColor $muted -Align 0
    # 脚注框左对齐时根据全宽排版；显式收窄到版心。
    Set-Cell $foot2 'LeftMargin' '0.20 in'
    Set-Cell $foot2 'RightMargin' '0.20 in'

    # 保存原生 Visio 文档，先确认退出状态，再分别以 Visio 导出两页 PNG。
    $vsdx = Join-Path $OutputDirectory 'visible-window-algorithm-flow.vsdx'
    $png1 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-overview.png'
    $png2 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-single-sample.png'
    foreach ($path in @($vsdx, $png1, $png2)) { if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Force } }

    $script:Visio.ScreenUpdating = $true
    $script:Visio.EventsEnabled = $true
    $doc.SaveAs($vsdx)
    $script:Visio.Settings.SetRasterExportResolution(3, 220.0, 220.0, 0)
    $script:Visio.Settings.SetRasterExportSize(2, 0.0, 0.0, 0)
    $script:Visio.Settings.RasterExportColorFormat = 4
    $script:Visio.Settings.RasterExportBackgroundColor = 16777215
    $script:Visio.Settings.RasterExportUseTransparencyColor = $false
    $p1.Export($png1)
    $p2.Export($png2)

    if (-not (Test-Path -LiteralPath $vsdx)) { throw 'Visio 未生成 VSDX 文件' }
    if (-not (Test-Path -LiteralPath $png1)) { throw 'Visio 未导出第一页 PNG' }
    if (-not (Test-Path -LiteralPath $png2)) { throw 'Visio 未导出第二页 PNG' }
    Write-Host "VSDX: $vsdx ($((Get-Item -LiteralPath $vsdx).Length) bytes)"
    Write-Host "PNG1: $png1 ($((Get-Item -LiteralPath $png1).Length) bytes)"
    Write-Host "PNG2: $png2 ($((Get-Item -LiteralPath $png2).Length) bytes)"
    Write-Host "Pages=$($doc.Pages.Count) ShapesP1=$($p1.Shapes.Count) ShapesP2=$($p2.Shapes.Count)"
}
catch {
    Write-Host "BUILD_FAILED: $($_.Exception.Message)"
    Write-Host $_.ScriptStackTrace
    exit 1
}
finally {
    try { if ($script:Stencil) { $script:Stencil.Close() } } catch { }
    try {
        if ($script:Doc) {
            $script:Doc.Saved = $true
            $script:Doc.Close()
        }
    } catch { }
    try { if ($script:Visio) { $script:Visio.Quit() } } catch { }
}
