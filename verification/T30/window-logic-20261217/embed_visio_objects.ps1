# 将六幅 Visio 流程图作为真正内嵌的 Visio OLE 对象放进 Word 草稿。
# 做法：
# 1) 从六页 Visio 源文件复制出六个单页 VSDX（Word 的一个 OLE 对象通常只显示一页）；
# 2) 用本机 Word 兼容自动化（WPS Word.Application）逐个找到 __VISIO_FIGURE_n__ 占位段，
#    删除占位文字但保留居中段落样式，再调用 AddOLEObject(LinkToFile=false) 内嵌对象；
# 3) 保存正式 DOCX，不改动 Markdown，也不导出 PDF。
param(
    [string]$DraftPath = 'G:\5-YG\space-ground-visible\verification\runtime\word-20261217\window-logic-word-draft.docx',
    [string]$SourceVsdx = 'G:\5-YG\space-ground-visible\docs\diagrams\visible-window-algorithm-flow.vsdx',
    [string]$OutputPath = 'G:\5-YG\space-ground-visible\docs\空间目标与地面目标可见窗口计算逻辑.docx',
    [string]$WorkDir = 'G:\5-YG\space-ground-visible\verification\runtime\word-20261217\embedded-ole',
    [double]$ObjectWidthPt = 442.2
)

$ErrorActionPreference = 'Stop'
foreach ($required in @($DraftPath, $SourceVsdx)) {
    if (-not (Test-Path -LiteralPath $required -PathType Leaf)) { throw "缺少输入文件: $required" }
}
[void][System.IO.Directory]::CreateDirectory($WorkDir)
$onePageFiles = @{}
$visio = $null
$word = $null
$doc = $null

try {
    # 生成单页 Visio 对象源。只在临时工作目录中删页，原始六页文件保持只读。
    $visio = New-Object -ComObject Visio.Application
    $visio.Visible = $false
    $visio.AlertResponse = 7
    for ($pageNo = 1; $pageNo -le 6; $pageNo++) {
        $single = Join-Path $WorkDir ("figure-{0}.vsdx" -f $pageNo)
        if (Test-Path -LiteralPath $single) { Remove-Item -LiteralPath $single -Force }
        Write-Host "splitting figure $pageNo ..."
        # 用只读隐藏方式打开（66 = 只读 + 隐藏），修改只发生在内存中，另存为单页副本；
        # 直接 Open 新复制文件在本机会被 Visio 后台恢复进程卡住，OpenEx 已实测稳定。
        $vdoc = $visio.Documents.OpenEx($SourceVsdx, 66)
        Write-Host "  opened pages=$($vdoc.Pages.Count)"
        if ($vdoc.Pages.Count -ne 6) { throw "源 VSDX 页数不是 6: $($vdoc.Pages.Count)" }
        for ($index = $vdoc.Pages.Count; $index -ge 1; $index--) {
            if ($index -ne $pageNo) {
                Write-Host "  delete page index=$index"
                $vdoc.Pages.Item($index).Delete(1)
                Write-Host "  remain=$($vdoc.Pages.Count)"
            }
        }
        if ($vdoc.Pages.Count -ne 1) { throw "拆页失败: page=$pageNo count=$($vdoc.Pages.Count)" }
        Write-Host "  saving single"
        $vdoc.SaveAs($single)
        Write-Host "  saved single"
        $vdoc.Close()
        $onePageFiles[$pageNo] = $single
        Write-Host "split figure $pageNo ok"
    }
    $visio.Quit()
    $visio = $null

    # 用 Word 兼容的自动化把占位符换成 InlineShape OLE 对象。
    # 本机 Microsoft Word 未安装，安装的是 WPS，其 Word.Application 兼容接口可生成标准 DOCX/OLE。
    $word = New-Object -ComObject Word.Application
    $word.Visible = $true
    $word.DisplayAlerts = 0
    $doc = $word.Documents.Open($DraftPath)

    $tokens = @(
        '__VISIO_FIGURE_1__', '__VISIO_FIGURE_2__', '__VISIO_FIGURE_3__',
        '__VISIO_FIGURE_4__', '__VISIO_FIGURE_5__', '__VISIO_FIGURE_6__'
    )
    for ($figure = 0; $figure -lt $tokens.Count; $figure++) {
        $token = $tokens[$figure]
        $pageNo = $figure + 1
        $found = $false
        for ($i = $doc.Paragraphs.Count; $i -ge 1; $i--) {
            $paragraph = $doc.Paragraphs.Item($i)
            if ($paragraph.Range.Text.Trim() -ne $token) { continue }
            # 只删除占位文字，不删除段落标记；因此段落自身的居中和“图片对象”样式仍在。
            $range = $paragraph.Range.Duplicate
            $range.End = $range.End - 1
            $range.Text = ''
            $range.Select()
            $word.Selection.Collapse(1)
            $shape = $word.Selection.InlineShapes.AddOLEObject(
                'Visio.Drawing.15', $onePageFiles[$pageNo], $false, $false
            )
            $shape.LockAspectRatio = -1
            $shape.Width = $ObjectWidthPt
            if ([Math]::Abs([double]$shape.Width - $ObjectWidthPt) -gt 1.0) {
                throw "OLE 对象宽度设置失败: figure=$pageNo width=$($shape.Width)"
            }
            Write-Host ("embedded figure {0}: type={1} width={2:N1}pt height={3:N1}pt" -f $pageNo, $shape.Type, $shape.Width, $shape.Height)
            $found = $true
            break
        }
        if (-not $found) { throw "未找到图片占位段: $token" }
    }

    # 确认占位文字全部消失。
    for ($i = $doc.Paragraphs.Count; $i -ge 1; $i--) {
        $text = $doc.Paragraphs.Item($i).Range.Text
        if ($text -match '__VISIO_FIGURE_') { throw "仍有未替换占位符: $text" }
    }

    if (Test-Path -LiteralPath $OutputPath) { Remove-Item -LiteralPath $OutputPath -Force }
    $doc.SaveAs($OutputPath)
    Write-Host "saved=$OutputPath bytes=$((Get-Item -LiteralPath $OutputPath).Length)"
    $doc.Close(0)
    $doc = $null
    $word.Quit()
    $word = $null
}
catch {
    Write-Host "EMBED_FAILED: $($_.Exception.Message)"
    Write-Host $_.ScriptStackTrace
    exit 1
}
finally {
    try { if ($doc) { $doc.Close(0) } } catch { }
    try { if ($word) { $word.Quit() } } catch { }
    try { if ($visio) { $visio.Quit() } } catch { }
}
