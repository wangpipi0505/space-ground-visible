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

$phase = 'RGB(109,40,217)'
$phaseDark = 'RGB(76,29,149)'
$phaseFill = 'RGB(247,243,255)'
$phaseLine = 'RGB(167,139,250)'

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
        "稳定过滤：≥2 点且 ≥0.001 s`n有阶段配置时并行判阶段 / 海拔 / 角色",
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

    $decisionYs = @(6.48, 5.82, 5.16, 4.50, 3.84, 3.18)
    $decisionTexts = @(
        '① 视线有效且未遮挡？',
        '② 视线距离在允许范围内？',
        '③ 视场半角锥内？',
        '④ 太阳回避满足要求？',
        '⑤ 姿态角在允许窗口内？',
        '⑥ 最大视线跟踪角速度满足？'
    )
    $detailTexts = @(
        "L = q − p，‖L‖ > 0`nWGS84 椭球：空间相切算遮挡，弹道相切算可见",
        "最近距离 ≤ d ≤ 最远距离（闭区间）`n最远距离为 0 表示不限",
        "天底轴：θ = arccos((−L/‖L‖)·R) ≤ 视场半角`nθ=90° 为水平面；等边界通过；与姿态窗口取交集",
        "α = arccos(U·S) ≥ 太阳回避半角；半角为 0 关闭`n空间目标：观测星本影豁免；地面目标：不豁免",
        "先俯仰、后方位，二者均取闭区间`n俯仰、方位窗口各自成对配置；垂直视线方位按 0° 处理",
        "ω = 两条三维视线夹角 / Δt ≤ 最大视线跟踪角速度`n空间目标 / 地面站载荷取前一精选步长`n地面目标取上一采样点（首点按 0）"
    )

    # 右侧统一“不可见”出口，六点共用。
    $rejectBox = New-Box -Page $p2 -Cx 9.81 -Cy 4.86 -Width 2.88 -Height 3.96 -Text "任一条件不通过`n`n→ 立即返回不可见`n`n不再检查后续条件" -Fill $rejectFill -Line $rejectLine -TextColor $reject -FontSize 13.0 -Rounding 0.14 -Bold 1 -LineWeight 1.4

    for ($i = 0; $i -lt 6; $i++) {
        $y = $decisionYs[$i]
        $diamond = New-Diamond -Page $p2 -Cx $spineX -Cy $y -Width $dW -Height $dH -Text $decisionTexts[$i] -FontSize 12.2 -Fill $white -Line $startLine
        # 左侧判定口径说明盒。
        $detail = New-Box -Page $p2 -Cx 2.26 -Cy $y -Width 3.66 -Height 0.56 -Text $detailTexts[$i] -Fill ('RGB(247,250,252)') -Line $grid -TextColor $muted -FontSize 9.6 -Rounding 0.06 -Bold 0 -Align 0 -LineWeight 0.75
        # 不通过：从菱形右顶点到右侧统一出口。
        New-Arrow -Page $p2 -X1 ($spineX + $dW / 2.0) -Y1 $y -X2 (9.81 - 2.88 / 2.0) -Y2 $y -Color $reject -Weight 1.15 | Out-Null
        $noLabel = New-TransparentText -Page $p2 -Cx 7.55 -Cy ($y + 0.10) -Width 0.30 -Height 0.20 -Text '否' -FontSize 9.5 -TextColor $reject -Bold 1 -Align 1
        # 通过：下一条判定；最后一条进入“可见”出口。
        if ($i -lt 5) {
            New-Arrow -Page $p2 -X1 $spineX -Y1 ($y - $dH / 2.0) -X2 $spineX -Y2 ($decisionYs[$i + 1] + $dH / 2.0) -Color $pass -Weight 1.25 | Out-Null
            $yesLabel = New-TransparentText -Page $p2 -Cx ($spineX + 0.24) -Cy (($y - $dH / 2.0 + $decisionYs[$i + 1] + $dH / 2.0) / 2.0) -Width 0.30 -Height 0.19 -Text '是' -FontSize 9.5 -TextColor $pass -Bold 1 -Align 1
        }
    }

    $visibleBox = New-Box -Page $p2 -Cx $spineX -Cy 2.36 -Width 3.52 -Height 0.46 -Text '可见：进入时间扫描与窗口整理' -Fill $passFill -Line $passLine -TextColor $pass -FontSize 13.0 -Rounding 0.13 -Bold 1 -LineWeight 1.25
    New-Arrow -Page $p2 -X1 $spineX -Y1 2.76 -X2 $spineX -Y2 2.59 -Color $pass -Weight 1.25 | Out-Null
    $yesLast = New-TransparentText -Page $p2 -Cx ($spineX + 0.24) -Cy 2.68 -Width 0.30 -Height 0.19 -Text '是' -FontSize 9.5 -TextColor $pass -Bold 1 -Align 1

    $footText = @'
注 1：本图仅列标准载荷（GROUND / SPACE）的六项几何与载荷条件。
注 2：空间目标任务在六项通过后，还须通过任务级“观测星—目标光照组合约束”（缺省 ANY 不限）；该过滤属于任务规划层。
注 3：地面站下传只判站点仰角与卫星光照（挂接对地载荷时复用除视场锥外的标准条件），视场锥不参与下传。
'@
    $foot2 = New-TransparentText -Page $p2 -Cx 5.845 -Cy 1.01 -Width 10.95 -Height 1.02 -Text $footText.TrimEnd() -FontSize 9.4 -TextColor $muted -Align 0
    # 脚注框左对齐时根据全宽排版；显式收窄到版心。
    Set-Cell $foot2 'LeftMargin' '0.20 in'
    Set-Cell $foot2 'RightMargin' '0.20 in'

    # =====================================================================
    # 图 3：标准对空载荷（SPACE）的观测流程
    # =====================================================================
    $p3 = $doc.Pages.Add()
    Initialize-Page -Page $p3 -Name '图3 对空载荷观测流程'

    $title3 = New-TransparentText -Page $p3 -Cx 4.75 -Cy 7.94 -Width 8.7 -Height 0.36 -Text '标准对空载荷观测流程（SPACE）' -FontSize 24 -TextColor $ink -Bold 1
    $sub3 = New-TransparentText -Page $p3 -Cx 4.98 -Cy 7.59 -Width 9.1 -Height 0.26 -Text '与标准对地载荷共用单时刻六条件判定；差异集中在默认约束和取值语义。' -FontSize 10.5 -TextColor $muted
    $deco3 = $p3.DrawLine(8.72, 7.88, 11.25, 7.88)
    Set-Cell $deco3 'LineColor' $spaceLine
    Set-Cell $deco3 'LineWeight' '2.2 pt'
    Set-Cell $deco3 'BeginArrow' '0'
    Set-Cell $deco3 'EndArrow' '0'

    $panelLeft3 = New-Box -Page $p3 -Cx 3.46 -Cy 4.22 -Width 6.08 -Height 6.28 -Fill $spaceFill -Line $spaceLine -Rounding 0.16 -LineWeight 1.1
    $panelRight3 = New-Box -Page $p3 -Cx 9.00 -Cy 4.22 -Width 4.52 -Height 6.28 -Fill 'RGB(248,250,252)' -Line $grid -Rounding 0.16 -LineWeight 1.0
    $headL3 = New-TransparentText -Page $p3 -Cx 3.45 -Cy 7.02 -Width 5.72 -Height 0.30 -Text 'A. 单时刻判定（与对地共用公式和顺序）' -FontSize 14.2 -TextColor $spaceDark -Bold 1 -Align 0

    $airRows = @(
        "① 视线有效且未被地球遮挡`n按目标类型采用空间 / 弹道遮挡口径",
        "② 探测距离：1000 km ≤ d ≤ 4000 km（默认）`n恰好等于边界也通过；最远距离 0 表示不限",
        "③ 视场半角锥（天底轴，默认 120°）`nθ = arccos((−L/‖L‖)·R) ≤ 半角；与姿态窗口同时生效",
        "④ 太阳回避：α ≥ 90°（默认）`n观测星处于地球本影时，本项豁免",
        "⑤ 姿态窗口（LVLH，默认窗口）`n俯仰 −4°～60°；方位 90°～270°",
        "⑥ 最大视线跟踪角速度（默认 0.3°/s）`n实际 ω ≤ 上限；0 或 −1 不限；启动角速度不参与"
    )
    $airYs = @(6.56, 5.96, 5.36, 4.76, 4.16, 3.56)
    $leftCenters3 = @(3.42)
    for ($i = 0; $i -lt $airRows.Count; $i++) {
        $rowBox = New-Box -Page $p3 -Cx 3.42 -Cy $airYs[$i] -Width 5.64 -Height 0.52 -Text $airRows[$i] -Fill $white -Line $spaceLine -TextColor $ink -FontSize 11.8 -Rounding 0.08 -Bold 0 -LineWeight 0.95
        if ($i -lt $airRows.Count - 1) {
            New-Arrow -Page $p3 -X1 3.42 -Y1 ($airYs[$i] - 0.26) -X2 3.42 -Y2 ($airYs[$i + 1] + 0.26) -Color $space -Weight 1.25 | Out-Null
        }
    }
    $airPass = New-Box -Page $p3 -Cx 3.42 -Cy 2.58 -Width 4.70 -Height 0.44 -Text '六项全过 → 单时刻几何 / 载荷可见' -Fill $passFill -Line $passLine -TextColor $pass -FontSize 12.4 -Rounding 0.12 -Bold 1 -LineWeight 1.2
    New-Arrow -Page $p3 -X1 3.42 -Y1 3.30 -X2 3.42 -Y2 2.80 -Color $pass -Weight 1.25 | Out-Null
    $airFootnoteBox = New-TransparentText -Page $p3 -Cx 3.42 -Cy 1.68 -Width 5.50 -Height 0.68 -Text "任务级光照组合过滤不属于上述六项判定。`n对空间目标任务，它在六项通过之后另行检查（见右侧分支）。" -FontSize 10.2 -TextColor $muted -Align 0

    $headR3 = New-TransparentText -Page $p3 -Cx 9.00 -Cy 7.02 -Width 4.18 -Height 0.30 -Text 'B. 后续流程按目标类型选择' -FontSize 14.2 -TextColor $ink -Bold 1 -Align 0
    $introR3 = New-TransparentText -Page $p3 -Cx 9.00 -Cy 6.63 -Width 4.10 -Height 0.46 -Text "对空 / 对地是载荷方向，不是目标类型。`n后续由输入的目标类型决定。" -FontSize 10.2 -TextColor $muted -Align 0

    # 空间目标支路。
    New-Box -Page $p3 -Cx 9.00 -Cy 6.08 -Width 3.80 -Height 0.32 -Text '观测空间目标' -Fill $space -Line $space -TextColor $white -FontSize 14.0 -Rounding 0.10 -Bold 1 | Out-Null
    $miniCenters3 = @(7.70, 9.00, 10.30)
    $miniSpaceTexts = @('轨道外推', '状态扫描', '归一 / 选优')
    $miniWidth = 1.16
    for ($i = 0; $i -lt 3; $i++) {
        New-Box -Page $p3 -Cx $miniCenters3[$i] -Cy 5.54 -Width $miniWidth -Height 0.46 -Text $miniSpaceTexts[$i] -Fill $white -Line $spaceLine -TextColor $spaceDark -FontSize 11.2 -Rounding 0.07 -Bold 0 -LineWeight 0.9 | Out-Null
        if ($i -lt 2) {
            New-Arrow -Page $p3 -X1 ($miniCenters3[$i] + $miniWidth / 2.0) -Y1 5.54 -X2 ($miniCenters3[$i + 1] - $miniWidth / 2.0) -Y2 5.54 -Color $space -Weight 1.1 | Out-Null
        }
    }
    $taskFilterBox = New-Box -Page $p3 -Cx 9.00 -Cy 4.94 -Width 4.05 -Height 0.44 -Text "空间目标：再叠加任务级光照组合过滤`nANY（缺省）表示不限，其余模式按允许状态过滤" -Fill 'RGB(245,240,255)' -Line 'RGB(167,139,250)' -TextColor 'RGB(91,33,182)' -FontSize 9.7 -Rounding 0.08 -Bold 0 -LineWeight 0.95
    Set-Cell $taskFilterBox 'LinePattern' '2'

    # 地面目标支路（使用对空载荷时仍走该目标类型分支）。
    New-Box -Page $p3 -Cx 9.00 -Cy 4.17 -Width 3.80 -Height 0.32 -Text '观测地面目标' -Fill $ground -Line $ground -TextColor $white -FontSize 14.0 -Rounding 0.10 -Bold 1 | Out-Null
    $miniGroundTexts = @('轨迹插值', '逐点判定', '稳定 / 选优')
    for ($i = 0; $i -lt 3; $i++) {
        New-Box -Page $p3 -Cx $miniCenters3[$i] -Cy 3.63 -Width $miniWidth -Height 0.46 -Text $miniGroundTexts[$i] -Fill $white -Line $groundLine -TextColor $groundDark -FontSize 11.2 -Rounding 0.07 -Bold 0 -LineWeight 0.9 | Out-Null
        if ($i -lt 2) {
            New-Arrow -Page $p3 -X1 ($miniCenters3[$i] + $miniWidth / 2.0) -Y1 3.63 -X2 ($miniCenters3[$i + 1] - $miniWidth / 2.0) -Y2 3.63 -Color $ground -Weight 1.1 | Out-Null
        }
    }
    $phaseNote3 = New-TransparentText -Page $p3 -Cx 9.00 -Cy 3.10 -Width 3.96 -Height 0.44 -Text "若有阶段配置：并行判阶段 / 海拔 / 角色`n载荷是否允许按「目标类型 × 阶段」查表（图 5）" -FontSize 9.4 -TextColor 'RGB(91,33,182)' -Align 1
    $usageNote3 = New-Box -Page $p3 -Cx 9.00 -Cy 2.16 -Width 3.95 -Height 1.18 -Text "对空载荷并非只用于空间目标：`n姿态窗口允许朝下且其他条件均满足时，`n也可观测地面目标。`n此时不必经过任务级光照组合过滤。" -Fill 'RGB(248,250,252)' -Line $grid -TextColor $muted -FontSize 10.3 -Rounding 0.09 -Bold 0 -LineWeight 0.85

    $foot3 = New-TransparentText -Page $p3 -Cx 5.845 -Cy 0.56 -Width 11.1 -Height 0.46 -Text '注：标准对空 / 对地载荷共用单时刻公式，本页为对空载荷的默认约束与适用路径。' -FontSize 9.7 -TextColor $muted -Align 1

    # =====================================================================
    # 图 4：标准对地载荷（GROUND）的观测流程
    # =====================================================================
    $p4 = $doc.Pages.Add()
    Initialize-Page -Page $p4 -Name '图4 对地载荷观测流程'

    $title4 = New-TransparentText -Page $p4 -Cx 4.85 -Cy 7.94 -Width 8.9 -Height 0.36 -Text '标准对地载荷观测流程（GROUND）' -FontSize 24 -TextColor $ink -Bold 1
    $sub4 = New-TransparentText -Page $p4 -Cx 5.00 -Cy 7.59 -Width 9.3 -Height 0.26 -Text '与标准对空载荷共用单时刻六条件判定；差异集中在默认约束、取值语义及可选地面站路径。' -FontSize 10.5 -TextColor $muted
    $deco4 = $p4.DrawLine(8.78, 7.88, 11.25, 7.88)
    Set-Cell $deco4 'LineColor' $groundLine
    Set-Cell $deco4 'LineWeight' '2.2 pt'
    Set-Cell $deco4 'BeginArrow' '0'
    Set-Cell $deco4 'EndArrow' '0'

    $panelLeft4 = New-Box -Page $p4 -Cx 3.46 -Cy 4.22 -Width 6.08 -Height 6.28 -Fill 'RGB(255,250,240)' -Line $groundLine -Rounding 0.16 -LineWeight 1.1
    $panelRight4 = New-Box -Page $p4 -Cx 9.00 -Cy 4.22 -Width 4.52 -Height 6.28 -Fill 'RGB(248,250,252)' -Line $grid -Rounding 0.16 -LineWeight 1.0
    $headL4 = New-TransparentText -Page $p4 -Cx 3.45 -Cy 7.02 -Width 5.72 -Height 0.30 -Text 'A. 单时刻判定（与对空共用公式和顺序）' -FontSize 14.2 -TextColor $groundDark -Bold 1 -Align 0

    $groundRows = @(
        "① 视线有效且未被地球遮挡`n按目标类型采用空间 / 弹道遮挡口径",
        "② 探测距离：1000 km ≤ d ≤ 4000 km（默认）`n恰好等于边界也通过；最远距离 0 表示不限",
        "③ 视场半角锥（天底轴，默认 57.5°）`nθ = arccos((−L/‖L‖)·R) ≤ 半角；与姿态窗口同时生效",
        "④ 太阳回避：α ≥ 45°（默认）`n始终执行，不因观测星进入地球本影而豁免",
        "⑤ 姿态窗口（LVLH，默认窗口）`n俯仰 −91°～0°；方位不限",
        "⑥ 最大视线跟踪角速度（默认 1°/s）`n实际 ω ≤ 上限；0 是真实零上限；−1 不允许；启动角速度不参与"
    )
    for ($i = 0; $i -lt $groundRows.Count; $i++) {
        New-Box -Page $p4 -Cx 3.42 -Cy $airYs[$i] -Width 5.64 -Height 0.52 -Text $groundRows[$i] -Fill $white -Line $groundLine -TextColor $ink -FontSize 11.8 -Rounding 0.08 -Bold 0 -LineWeight 0.95 | Out-Null
        if ($i -lt $groundRows.Count - 1) {
            New-Arrow -Page $p4 -X1 3.42 -Y1 ($airYs[$i] - 0.26) -X2 3.42 -Y2 ($airYs[$i + 1] + 0.26) -Color $ground -Weight 1.25 | Out-Null
        }
    }
    $groundPass = New-Box -Page $p4 -Cx 3.42 -Cy 2.58 -Width 4.70 -Height 0.44 -Text '六项全过 → 单时刻几何 / 载荷可见' -Fill $passFill -Line $passLine -TextColor $pass -FontSize 12.4 -Rounding 0.12 -Bold 1 -LineWeight 1.2
    New-Arrow -Page $p4 -X1 3.42 -Y1 3.30 -X2 3.42 -Y2 2.80 -Color $pass -Weight 1.25 | Out-Null
    $groundFootnoteBox = New-TransparentText -Page $p4 -Cx 3.42 -Cy 1.68 -Width 5.50 -Height 0.68 -Text "地面站下传不适用视场锥；挂接对地载荷时只复用上述除视场锥外的五项，`n传统主线下传只用站点仰角与卫星光照。" -FontSize 10.2 -TextColor $muted -Align 0

    $headR4 = New-TransparentText -Page $p4 -Cx 9.00 -Cy 7.02 -Width 4.18 -Height 0.30 -Text 'B. 后续流程按目标类型选择' -FontSize 14.2 -TextColor $ink -Bold 1 -Align 0
    $introR4 = New-TransparentText -Page $p4 -Cx 9.00 -Cy 6.63 -Width 4.10 -Height 0.46 -Text "对空 / 对地是载荷方向，不是目标类型。`n后续由输入的目标类型决定。" -FontSize 10.2 -TextColor $muted -Align 0

    New-Box -Page $p4 -Cx 9.00 -Cy 6.08 -Width 3.80 -Height 0.32 -Text '观测空间目标' -Fill $space -Line $space -TextColor $white -FontSize 14.0 -Rounding 0.10 -Bold 1 | Out-Null
    for ($i = 0; $i -lt 3; $i++) {
        New-Box -Page $p4 -Cx $miniCenters3[$i] -Cy 5.54 -Width $miniWidth -Height 0.46 -Text $miniSpaceTexts[$i] -Fill $white -Line $spaceLine -TextColor $spaceDark -FontSize 11.2 -Rounding 0.07 -Bold 0 -LineWeight 0.9 | Out-Null
        if ($i -lt 2) {
            New-Arrow -Page $p4 -X1 ($miniCenters3[$i] + $miniWidth / 2.0) -Y1 5.54 -X2 ($miniCenters3[$i + 1] - $miniWidth / 2.0) -Y2 5.54 -Color $space -Weight 1.1 | Out-Null
        }
    }
    $taskFilterBox4 = New-Box -Page $p4 -Cx 9.00 -Cy 4.94 -Width 4.05 -Height 0.44 -Text "若用于观测空间目标：还要满足任务级光照组合过滤`nANY（缺省）表示不限，其余模式按允许状态过滤" -Fill 'RGB(245,240,255)' -Line 'RGB(167,139,250)' -TextColor 'RGB(91,33,182)' -FontSize 9.7 -Rounding 0.08 -Bold 0 -LineWeight 0.95
    Set-Cell $taskFilterBox4 'LinePattern' '2'

    New-Box -Page $p4 -Cx 9.00 -Cy 4.17 -Width 3.80 -Height 0.32 -Text '观测地面目标' -Fill $ground -Line $ground -TextColor $white -FontSize 14.0 -Rounding 0.10 -Bold 1 | Out-Null
    for ($i = 0; $i -lt 3; $i++) {
        New-Box -Page $p4 -Cx $miniCenters3[$i] -Cy 3.63 -Width $miniWidth -Height 0.46 -Text $miniGroundTexts[$i] -Fill $white -Line $groundLine -TextColor $groundDark -FontSize 11.2 -Rounding 0.07 -Bold 0 -LineWeight 0.9 | Out-Null
        if ($i -lt 2) {
            New-Arrow -Page $p4 -X1 ($miniCenters3[$i] + $miniWidth / 2.0) -Y1 3.63 -X2 ($miniCenters3[$i + 1] - $miniWidth / 2.0) -Y2 3.63 -Color $ground -Weight 1.1 | Out-Null
        }
    }
    $phaseNote4 = New-TransparentText -Page $p4 -Cx 9.00 -Cy 3.10 -Width 3.96 -Height 0.44 -Text "若有阶段配置：并行判阶段 / 海拔 / 角色`n载荷是否允许按「目标类型 × 阶段」查表（图 5）" -FontSize 9.4 -TextColor 'RGB(91,33,182)' -Align 1
    $stationNote4 = New-Box -Page $p4 -Cx 9.00 -Cy 2.20 -Width 3.95 -Height 1.12 -Text "地面站链路（可选路径）`n在站点仰角、卫星光照要求之外，`n复用除视场锥外的五项标准载荷判定。`n生产下传主线固定不启用这条路径。" -Fill $stationFill -Line $stationLine -TextColor $stationDark -FontSize 10.4 -Rounding 0.09 -Bold 0 -LineWeight 0.85

    $foot4 = New-TransparentText -Page $p4 -Cx 5.845 -Cy 0.56 -Width 11.1 -Height 0.46 -Text '注：标准对空 / 对地载荷共用单时刻公式，本页为对地载荷的默认约束与适用路径。' -FontSize 9.7 -TextColor $muted -Align 1

    # =====================================================================
    # 图 5：地面站下传窗口（站点仰角 + 光照，可选对地载荷）
    # =====================================================================
    $p5 = $doc.Pages.Add()
    Initialize-Page -Page $p5 -Name '图6 地面站下传窗口流程'

    $title5 = New-TransparentText -Page $p5 -Cx 4.35 -Cy 7.94 -Width 8.2 -Height 0.36 -Text '地面站下传窗口算法流程' -FontSize 24 -TextColor $ink -Bold 1
    $sub5 = New-TransparentText -Page $p5 -Cx 5.25 -Cy 7.59 -Width 10.2 -Height 0.26 -Text '生产主线用“站点仰角 + 卫星光照”；挂接对地载荷时只复用标准五项判定，不含视场锥。' -FontSize 10.5 -TextColor $muted
    $deco5 = $p5.DrawLine(8.32, 7.88, 11.25, 7.88)
    Set-Cell $deco5 'LineColor' $stationLine
    Set-Cell $deco5 'LineWeight' '2.2 pt'
    Set-Cell $deco5 'BeginArrow' '0'
    Set-Cell $deco5 'EndArrow' '0'

    $start5 = New-Box -Page $p5 -Cx 5.845 -Cy 7.10 -Width 10.45 -Height 0.38 -Text '输入：卫星轨道 · 站址经纬高 · 时段与步长 · 仰角范围 · 光照要求 · 前 / 后保护 · 允许断链' -Fill $startFill -Line $startLine -TextColor $ink -FontSize 11.4 -Rounding 0.14 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 6.91 -X2 5.845 -Y2 6.72 -Color $muted | Out-Null

    $stage1 = New-Box -Page $p5 -Cx 5.845 -Cy 6.38 -Width 10.55 -Height 0.66 -Text "① 站点几何与观测角（逐采样时刻）`n站址 WGS84 → ECEF；卫星 TEME → ECEF（GMST）；E = atan2(up, √(east² + north²))`n保存的最小观测角为正时折半；最高仰角 ≤ 0 表示不限上限" -Fill $stationFill -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 6.05 -X2 5.845 -Y2 5.94 -Color $station -Weight 1.25 | Out-Null
    $stage2 = New-Box -Page $p5 -Cx 5.845 -Cy 5.59 -Width 10.55 -Height 0.68 -Text "② 单时刻可见性（状态为布尔值）`n站点仰角 E ∈ [Emin, Emax]；卫星光照满足 ANY / SUNLIT / SHADOW`n若挂接对地载荷：再通过标准五项判定（图 2 中不含视场锥）；否则只判仰角与光照" -Fill $white -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 5.25 -X2 5.845 -Y2 5.14 -Color $station -Weight 1.25 | Out-Null
    $stage3 = New-Box -Page $p5 -Cx 5.845 -Cy 4.82 -Width 10.55 -Height 0.62 -Text "③ 时间扫描：粗选 30 s → 自适应探针（最小关注事件 30 s）→ 精选 1 s`n布尔状态扫描；起点为首个可见采样点，原始终点为末个可见采样点" -Fill $stationFill -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 4.51 -X2 5.845 -Y2 4.30 -Color $station -Weight 1.25 | Out-Null
    $stage4 = New-Box -Page $p5 -Cx 5.845 -Cy 3.84 -Width 10.55 -Height 0.92 -Text "④ 窗口整理（固定顺序，顺序影响结果）`n1 状态型前保护（仅非 ANY 且前保护 > 0） → 2 排序并按允许断链归并`n→ 3 扣前 / 后保护（ANY 扣前；统一减后） → 4 瞬时段过滤（非 ANY 且前保护 > 0，<30 s 丢弃）" -Fill $white -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 3.38 -X2 5.845 -Y2 3.10 -Color $station -Weight 1.25 | Out-Null
    $stage5 = New-Box -Page $p5 -Cx 5.845 -Cy 2.86 -Width 10.55 -Height 0.48 -Text '⑤ 多链路覆盖归并：仅合并重叠或首尾相接窗口（间隔 1 ms 也不合并）' -Fill $stationFill -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0
    New-Arrow -Page $p5 -X1 5.845 -Y1 2.62 -X2 5.845 -Y2 2.26 -Color $station -Weight 1.25 | Out-Null
    $stage6 = New-Box -Page $p5 -Cx 5.845 -Cy 2.00 -Width 10.55 -Height 0.50 -Text "⑥ 校验与输出`n自选时段须完整落在单条覆盖窗口内；输出单链路窗口 + 连续覆盖窗口" -Fill $white -Line $stationLine -TextColor $ink -FontSize 10.9 -Rounding 0.08 -Bold 0 -LineWeight 1.0

    $foot5 = New-TransparentText -Page $p5 -Cx 5.845 -Cy 0.77 -Width 10.95 -Height 0.76 -Text "注 1：生产下传主线只使用站点仰角与卫星光照，不挂接对地载荷；挂接载荷的路径复用图 2 中除视场锥外的五项标准判定。`n注 2：ANY 模式不执行 30 s 瞬时段过滤；前 / 后保护、允许断链和最小观测角换算的细节见正文第 5 章。" -FontSize 9.5 -TextColor $muted -Align 1

    # =====================================================================
    # 图 6：地面目标的阶段约束窗口（与原始窗口并列计算）
    # =====================================================================
    $p6 = $doc.Pages.Add()
    Initialize-Page -Page $p6 -Name '图5 地面目标阶段约束流程'

    $title6 = New-TransparentText -Page $p6 -Cx 4.60 -Cy 7.94 -Width 8.7 -Height 0.36 -Text '地面目标阶段约束窗口流程' -FontSize 24 -TextColor $ink -Bold 1
    $sub6 = New-TransparentText -Page $p6 -Cx 5.25 -Cy 7.59 -Width 10.25 -Height 0.26 -Text '适用于弹道 / 高超目标；与原始可见性并列计算，原窗口不变，不自动切换载荷。' -FontSize 10.5 -TextColor $muted
    $deco6 = $p6.DrawLine(8.64, 7.88, 11.25, 7.88)
    Set-Cell $deco6 'LineColor' $phaseLine
    Set-Cell $deco6 'LineWeight' '2.2 pt'
    Set-Cell $deco6 'BeginArrow' '0'
    Set-Cell $deco6 'EndArrow' '0'

    $panelLeft6 = New-Box -Page $p6 -Cx 2.90 -Cy 4.20 -Width 4.98 -Height 6.32 -Fill $phaseFill -Line $phaseLine -Rounding 0.16 -LineWeight 1.1
    $panelRight6 = New-Box -Page $p6 -Cx 8.46 -Cy 4.20 -Width 5.60 -Height 6.32 -Fill 'RGB(248,250,252)' -Line $grid -Rounding 0.16 -LineWeight 1.0
    $headL6 = New-TransparentText -Page $p6 -Cx 2.90 -Cy 7.03 -Width 4.60 -Height 0.30 -Text 'A. 每个采样点的并列状态机' -FontSize 14.2 -TextColor $phaseDark -Bold 1 -Align 0

    $orig6 = New-Box -Page $p6 -Cx 2.90 -Cy 6.39 -Width 4.48 -Height 0.56 -Text "原始路径（始终计算）`n几何 / 载荷可见 → 独立状态链 → 原始窗口不变" -Fill $passFill -Line $passLine -TextColor $pass -FontSize 10.9 -Rounding 0.09 -Bold 0 -LineWeight 0.95
    New-Arrow -Page $p6 -X1 2.90 -Y1 6.11 -X2 2.90 -Y2 5.92 -Color $phase -Weight 1.25 | Out-Null

    $stageRows = @(
        "① 判阶段：目标类型 + 相对发射秒数",
        "② 判相机允许：目标类型 × 阶段 × 载荷大类 / 角色",
        "③ 判海拔（全阶段）：目标 WGS84 海拔 ≥ 最低海拔门槛"
    )
    $stageYs = @(5.68, 5.06, 4.44)
    for ($i = 0; $i -lt 3; $i++) {
        New-Box -Page $p6 -Cx 2.90 -Cy $stageYs[$i] -Width 4.48 -Height 0.44 -Text $stageRows[$i] -Fill $white -Line $phaseLine -TextColor $ink -FontSize 10.8 -Rounding 0.08 -Bold 0 -LineWeight 0.95 | Out-Null
        if ($i -lt 2) {
            New-Arrow -Page $p6 -X1 2.90 -Y1 ($stageYs[$i] - 0.22) -X2 2.90 -Y2 ($stageYs[$i + 1] + 0.22) -Color $phase -Weight 1.25 | Out-Null
        }
    }
    New-Arrow -Page $p6 -X1 2.90 -Y1 4.22 -X2 2.90 -Y2 4.02 -Color $phase -Weight 1.25 | Out-Null
    $phaseAnd6 = New-Box -Page $p6 -Cx 2.90 -Cy 3.77 -Width 4.48 -Height 0.48 -Text '阶段可见 = 原始可见 AND 相机允许 AND 海拔允许' -Fill $white -Line $phase -TextColor $phaseDark -FontSize 10.8 -Rounding 0.08 -Bold 1 -LineWeight 0.95
    New-Arrow -Page $p6 -X1 2.90 -Y1 3.53 -X2 2.90 -Y2 3.32 -Color $phase -Weight 1.25 | Out-Null
    $phaseStable6 = New-Box -Page $p6 -Cx 2.90 -Cy 3.07 -Width 4.48 -Height 0.48 -Text '独立状态链 → 稳定过滤（≥2 点且时长 ≥0.001 s）' -Fill $white -Line $phaseLine -TextColor $ink -FontSize 10.6 -Rounding 0.08 -Bold 0 -LineWeight 0.95
    New-Arrow -Page $p6 -X1 2.90 -Y1 2.83 -X2 2.90 -Y2 2.62 -Color $phase -Weight 1.25 | Out-Null
    $phaseOut6 = New-Box -Page $p6 -Cx 2.90 -Cy 2.37 -Width 3.74 -Height 0.44 -Text '阶段约束窗口（独立输出）' -Fill $phaseDark -Line $phaseDark -TextColor $white -FontSize 12.0 -Rounding 0.11 -Bold 1 -LineWeight 1.0
    $phaseNote6 = New-TransparentText -Page $p6 -Cx 2.90 -Cy 1.57 -Width 4.45 -Height 0.76 -Text "未配置阶段的目标不做过滤；`n不自动切换载荷，只按允许矩阵筛选原有的每颗卫星 / 每个载荷结果。`n原窗口与阶段窗口分别输出。" -FontSize 9.8 -TextColor $muted -Align 0

    $headR6 = New-TransparentText -Page $p6 -Cx 8.46 -Cy 7.03 -Width 5.25 -Height 0.30 -Text 'B. 载荷允许矩阵（目标类型 × 阶段）' -FontSize 14.2 -TextColor $ink -Bold 1 -Align 0
    $legend6 = New-TransparentText -Page $p6 -Cx 8.46 -Cy 6.72 -Width 5.10 -Height 0.24 -Text '✓ 允许　　× 不允许　　对空：两类相机角色同权' -FontSize 9.4 -TextColor $muted -Align 0

    $colWidths = @(0.95, 1.82, 0.93, 0.86, 0.82)
    $colNames = @('目标类型', '飞行阶段', "对地`n监视引导", "对地`n精跟", "对空`n两类角色相同")
    $colX = @()
    $cursor = 5.77
    for ($c = 0; $c -lt $colWidths.Count; $c++) {
        $colX += $cursor + $colWidths[$c] / 2.0
        $cursor += $colWidths[$c]
    }
    for ($c = 0; $c -lt $colWidths.Count; $c++) {
        New-Box -Page $p6 -Cx $colX[$c] -Cy 6.36 -Width $colWidths[$c] -Height 0.52 -Text $colNames[$c] -Fill $phaseDark -Line $phaseDark -TextColor $white -FontSize 9.4 -Rounding 0.02 -Bold 1 -LineWeight 0.6 | Out-Null
    }

    $matrixRows = @(
        @{ Type = '弹道'; Phase = '助推段'; GroundSurveillance = $true; GroundFine = $true; Air = $false },
        @{ Type = '弹道'; Phase = '关机后自由段'; GroundSurveillance = $true; GroundFine = $false; Air = $true },
        @{ Type = '弹道'; Phase = '再入段'; GroundSurveillance = $true; GroundFine = $true; Air = $false },
        @{ Type = '高超'; Phase = '助推段'; GroundSurveillance = $true; GroundFine = $true; Air = $false },
        @{ Type = '高超'; Phase = '滑翔前过渡段'; GroundSurveillance = $false; GroundFine = $false; Air = $true },
        @{ Type = '高超'; Phase = '滑翔段'; GroundSurveillance = $true; GroundFine = $true; Air = $false },
        @{ Type = '高超'; Phase = '滑翔后间隔段'; GroundSurveillance = $false; GroundFine = $false; Air = $true },
        @{ Type = '高超'; Phase = '再入段'; GroundSurveillance = $true; GroundFine = $true; Air = $false }
    )
    $rowTop = 6.10
    $rowH = 0.365
    for ($r = 0; $r -lt $matrixRows.Count; $r++) {
        $row = $matrixRows[$r]
        $cy = $rowTop - $rowH * ($r + 0.5)
        $rowFill = if ($row.Type -eq '弹道') { $spaceFill } else { $groundFill }
        New-Box -Page $p6 -Cx $colX[0] -Cy $cy -Width $colWidths[0] -Height $rowH -Text $row.Type -Fill $rowFill -Line $grid -TextColor $ink -FontSize 9.7 -Rounding 0.02 -Bold 1 -LineWeight 0.55 | Out-Null
        New-Box -Page $p6 -Cx $colX[1] -Cy $cy -Width $colWidths[1] -Height $rowH -Text $row.Phase -Fill $rowFill -Line $grid -TextColor $ink -FontSize 9.5 -Rounding 0.02 -Bold 0 -LineWeight 0.55 | Out-Null
        $marks = @(
            @{ Allowed = $row.GroundSurveillance },
            @{ Allowed = $row.GroundFine },
            @{ Allowed = $row.Air }
        )
        for ($m = 0; $m -lt 3; $m++) {
            $allowed = $marks[$m].Allowed
            $mark = if ($allowed) { '✓' } else { '×' }
            $markColor = if ($allowed) { $pass } else { $reject }
            New-Box -Page $p6 -Cx $colX[2 + $m] -Cy $cy -Width $colWidths[2 + $m] -Height $rowH -Text $mark -Fill $rowFill -Line $grid -TextColor $markColor -FontSize 12.0 -Rounding 0.02 -Bold 1 -LineWeight 0.55 | Out-Null
        }
    }

    $matrixNote6 = New-TransparentText -Page $p6 -Cx 8.46 -Cy 2.49 -Width 5.12 -Height 1.30 -Text "角色：显式指定优先；标准载荷未指定时按监视引导。对空两种角色同权。`n口径：阶段、相机允许、海拔门槛三者取合取；海拔门槛全阶段生效。`n边界：阶段按固定顺序判定，发射前相对时间 < −1×10⁻⁹ s 不允许。`n前提：声明阶段参数才过滤；多目标任一目标声明时，`n其余目标也输出阶段结果（不过滤）。" -FontSize 9.25 -TextColor $muted -Align 0
    $foot6 = New-TransparentText -Page $p6 -Cx 5.845 -Cy 0.56 -Width 11.05 -Height 0.46 -Text '注：阶段允许矩阵是业务规则，对所有目标观测均按同一规则筛选；空间目标观测与地面站传统下传没有这一阶段过滤。' -FontSize 9.35 -TextColor $muted -Align 1

    # 图5（阶段约束）位于正文4.5节，图6（地面站）位于5.5节；按正文出现顺序调整 Visio 页序。
    $p5.Index = 6

    # 保存原生 Visio 文档，先确认退出状态，再分别以 Visio 导出六页 PNG。
    $vsdx = Join-Path $OutputDirectory 'visible-window-algorithm-flow.vsdx'
    $png1 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-overview.png'
    $png2 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-single-sample.png'
    $png3 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-air-payload.png'
    $png4 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-ground-payload.png'
    $png5 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-ground-station.png'
    $png6 = Join-Path $OutputDirectory 'visible-window-algorithm-flow-target-phase.png'
    foreach ($path in @($vsdx, $png1, $png2, $png3, $png4, $png5, $png6)) { if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Force } }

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
    $p3.Export($png3)
    $p4.Export($png4)
    $p5.Export($png5)
    $p6.Export($png6)

    if (-not (Test-Path -LiteralPath $vsdx)) { throw 'Visio 未生成 VSDX 文件' }
    if (-not (Test-Path -LiteralPath $png1)) { throw 'Visio 未导出第一页 PNG' }
    if (-not (Test-Path -LiteralPath $png2)) { throw 'Visio 未导出第二页 PNG' }
    if (-not (Test-Path -LiteralPath $png3)) { throw 'Visio 未导出第三页 PNG' }
    if (-not (Test-Path -LiteralPath $png4)) { throw 'Visio 未导出第四页 PNG' }
    if (-not (Test-Path -LiteralPath $png5)) { throw 'Visio 未导出第五页 PNG' }
    if (-not (Test-Path -LiteralPath $png6)) { throw 'Visio 未导出第六页 PNG' }
    Write-Host "VSDX: $vsdx ($((Get-Item -LiteralPath $vsdx).Length) bytes)"
    Write-Host "PNG1: $png1 ($((Get-Item -LiteralPath $png1).Length) bytes)"
    Write-Host "PNG2: $png2 ($((Get-Item -LiteralPath $png2).Length) bytes)"
    Write-Host "PNG3: $png3 ($((Get-Item -LiteralPath $png3).Length) bytes)"
    Write-Host "PNG4: $png4 ($((Get-Item -LiteralPath $png4).Length) bytes)"
    Write-Host "PNG5: $png5 ($((Get-Item -LiteralPath $png5).Length) bytes)"
    Write-Host "PNG6: $png6 ($((Get-Item -LiteralPath $png6).Length) bytes)"
    Write-Host "Pages=$($doc.Pages.Count) ShapesP1=$($p1.Shapes.Count) ShapesP2=$($p2.Shapes.Count) ShapesP3=$($p3.Shapes.Count) ShapesP4=$($p4.Shapes.Count) ShapesP5=$($p5.Shapes.Count) ShapesP6=$($p6.Shapes.Count)"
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
