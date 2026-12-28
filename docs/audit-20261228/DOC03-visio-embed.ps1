# DOC03 第二步（v2）：Word COM 后处理——5 张 Visio 流程图 PNG 内联图片替换为 Visio OLE 对象。
# 说明：
#   1) 本机 Word.Application COM 由 WPS 兼容外壳实现（MS WINWORD 未安装；New-Object 实测拉起 wps.exe，
#      自报 Microsoft Word 12.0），接口按 Word 对象模型调用；ClassType=Visio.Drawing.15 与老版 docx 一致
#      （DOC02 方案 3.5/3.7.4；本机注册表实测该 ProgID 指向 Office16 VISIO.EXE），备选 Visio.Drawing.11。
#   2) WPS 的 InlineShapes 集合把 10 个显示公式也计入（21 个成员），故不用固定索引：按
#      "样式=图片对象(165)"过滤出 11 张图，其集合序 = 文档序（Start 单调递增实测），
#      与 DOC03-build 阶段的 SHA-256 哈希映射 [S1,F1,P1,P4,P3,F2,P5,F3,F4,P2,F5] 对齐，
#      流程图 = 图片序 #2,#6,#8,#9,#11；替换前再校验其后随段样式为"题注文本"(164)。
#   3) 降序替换并按 Range.Start 重定位，避免索引位移；保持题注段落不动；恢复原图尺寸。
# 任何失败：不保存退出（目标文件保持 Word COM 前状态），退出码非 0。
$ErrorActionPreference = 'Stop'
$base   = 'G:\5-YG\space-ground-visible'
$docx   = Join-Path $base 'docs\可见窗口算法说明-20261228.docx'
$figDir = Join-Path $base 'docs\算法说明图示-20261228'
$resultJson = Join-Path $base 'tmp-doc03\doc03-com-result.json'
$classIds = @('Visio.Drawing.15', 'Visio.Drawing.11')

# 图片序(1基) → (题注前缀, vsdx)；文档序哈希映射见 DOC03-build 阶段输出
$figPlan = @{
  2  = @{ cap = '图 4-1'; file = 'F1-可见性判定主流程.vsdx' }
  6  = @{ cap = '图 5-1'; file = 'F2-下传规划与窗口归一化.vsdx' }
  8  = @{ cap = '图 6-1'; file = 'F3-窗口搜索与best选取.vsdx' }
  9  = @{ cap = '图 7-1'; file = 'F4-弹道目标窗口与发射偏移搜索.vsdx' }
  11 = @{ cap = '图 8-1'; file = 'F5-光照三态判定与豁免衔接.vsdx' }
}

$winwordBefore = @(Get-Process -Name WINWORD -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
$visioBefore = @(Get-Process -Name VISIO -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
$wpsBefore = @(Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
Write-Output ("进程基线: WINWORD={0} VISIO={1} wps={2} 个(用户常驻)" -f $winwordBefore.Count, $visioBefore.Count, $wpsBefore.Count)
if ($winwordBefore.Count -ne 0) { Write-Output 'ABORT: 已有 WINWORD 运行'; exit 4 }

$word = $null; $doc = $null; $saved = $false
try {
  $word = New-Object -ComObject Word.Application
  $word.Visible = $false
  $word.DisplayAlerts = 0
  Write-Output ("COM 实现自报: Name={0} Version={1} Build={2}" -f $word.Name, $word.Version, $word.Build)
  $doc = $word.Documents.Open($docx, $false)
  Write-Output ("打开成功: InlineShapes={0}" -f $doc.InlineShapes.Count)

  # —— 定位 11 张图片（样式=图片对象）——
  $pics = @()   # @{ picNo; idx; start }
  $idxTotal = $doc.InlineShapes.Count
  $picNo = 0
  foreach ($i in 1..$idxTotal) {
    $s = $doc.InlineShapes.Item($i)
    $sty = ''
    try { $sty = $s.Range.Paragraphs.Item(1).Style.NameLocal } catch { $sty = '' }
    if ($sty -eq '图片对象') { $picNo++; $pics += @{ picNo = $picNo; idx = $i; start = $s.Range.Start } }
  }
  Write-Output ("样式=图片对象 的内联形状: {0} 张（预期 11）" -f $pics.Count)
  if ($pics.Count -ne 11) { throw "图片段应 11 张，实测 $($pics.Count)" }
  $starts = @($pics | ForEach-Object { $_.start })
  $sorted = @($starts | Sort-Object)
  for ($k = 0; $k -lt $starts.Count; $k++) { if ($starts[$k] -ne $sorted[$k]) { throw 'InlineShapes 未按文档序返回' } }

  # —— 题注校验：5 个目标图的下一非空段样式必须为 题注文本 ——
  foreach ($picNo in @(2, 6, 8, 9, 11)) {
    $info = $pics | Where-Object { $_.picNo -eq $picNo }
    $s = $doc.InlineShapes.Item($info.idx)
    # 段落边界法：图片所在段之后的第一段（从所在段 Range.End 起算，规避段内残段）
    $imgPara = $s.Range.Paragraphs.Item(1)
    $nextPara = $doc.Range($imgPara.Range.End, $doc.Content.End).Paragraphs.Item(1)
    $capText = ($nextPara.Range.Text -replace "[`r`n`a]", '').Trim()
    if ($capText.Length -gt 40) { $capText = $capText.Substring(0, 40) }
    $capStyle = ''
    try { $capStyle = $nextPara.Style.NameLocal } catch { $capStyle = "$($nextPara.Style)" }
    Write-Output ("预检 图片#{0}(idx={1}, start={2}): 下一段='{3}' 样式='{4}' 期望题注='{5}'" -f $picNo, $info.idx, $info.start, $capText, $capStyle, $figPlan[$picNo].cap)
    if ($capStyle -ne '题注文本') { throw "图片#$picNo 下一段样式应为 题注文本，实测 '$capStyle'" }
    if (-not $capText.StartsWith($figPlan[$picNo].cap)) { throw "图片#$picNo 下一段文本'$capText' 不以 '$($figPlan[$picNo].cap)' 开头" }
  }

  # —— 降序替换 ——
  $replaced = @()
  foreach ($picNo in @(11, 9, 8, 6, 2)) {
    $info = $pics | Where-Object { $_.picNo -eq $picNo }
    $target = $null
    foreach ($i in 1..$doc.InlineShapes.Count) {
      $s = $doc.InlineShapes.Item($i)
      if ($s.Range.Start -eq $info.start) { $target = $s; break }
    }
    if (-not $target) { throw "start=$($info.start) 未重新定位到内联形状" }
    $w = $target.Width; $h = $target.Height
    $vsdx = Join-Path $figDir $figPlan[$picNo].file
    if (-not (Test-Path $vsdx)) { throw "vsdx 不存在: $vsdx" }
    $rng = $target.Range
    $rng.Delete()
    $rng.Select()
    $new = $null; $used = ''
    foreach ($cid in $classIds) {
      try { $new = $word.Selection.InlineShapes.AddOLEObject($cid, $vsdx, $false, $false) } catch { $new = $null }
      if ($new) { $used = $cid; break }
      Write-Output ("ClassType={0} 失败，尝试下一个" -f $cid)
    }
    if (-not $new) { throw "AddOLEObject 全部失败（图片#$picNo）" }
    $new.Width = $w; $new.Height = $h
    $replaced += @{ picNo = $picNo; cap = $figPlan[$picNo].cap; vsdx = $vsdx; classType = $used;
                    progid = "$($new.ProgID)"; type = [int]$new.Type; w = [math]::Round($w,1); h = [math]::Round($h,1) }
    Write-Output ("替换 图片#{0} {1} <- {2} ClassType={3} ProgID={4} Type={5} 尺寸={6}x{7}pt" -f $picNo, $figPlan[$picNo].cap, $figPlan[$picNo].file, $used, $new.ProgID, $new.Type, [math]::Round($w,1), [math]::Round($h,1))
  }

  # —— 替换后核查 ——（WPS COM 的 InlineShape.ProgID 返回空串，故按 Type=1(嵌入OLE) 计数；
  #   ProgID 的权威校验在保存后由 python 解包 document.xml 的 o:OLEObject 属性完成）
  $after = $doc.InlineShapes.Count
  $oleCount = 0; $picCount = 0; $shapesLog = @()
  foreach ($i in 1..$after) {
    $s = $doc.InlineShapes.Item($i)
    $progid = "$($s.ProgID)"
    $shapesLog += @{ i = $i; type = [int]$s.Type; progid = $progid; w = [math]::Round($s.Width,1); h = [math]::Round($s.Height,1) }
    if ([int]$s.Type -eq 1) { $oleCount++ }
    elseif ([int]$s.Type -eq 3) { $picCount++ }
  }
  Write-Output ("替换后 InlineShapes={0}，嵌入OLE(Type=1)={1}，剩余图片(Type=3)={2}" -f $after, $oleCount, $picCount)
  if ($oleCount -ne 5) { throw "嵌入 OLE 应 5 个，实测 $oleCount" }
  if ($picCount -ne 6) { throw "剩余 PNG 图片应 6 张，实测 $picCount" }

  $doc.Repaginate()
  $pages = $doc.ComputeStatistics(2)
  Write-Output ("页数={0}" -f $pages)

  $doc.Save()
  $saved = $true
  Write-Output '已保存'
  $doc.Close(0)
  $doc = $null
  $word.Quit()
  $word = $null
  [GC]::Collect(); [GC]::WaitForPendingFinalizers()

  Start-Sleep -Seconds 3
  $winwordAfter = @(Get-Process -Name WINWORD -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
  $visioAfter = @(Get-Process -Name VISIO -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
  $wpsAfter = @(Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id })
  $mine = @($wpsAfter | Where-Object { $wpsBefore -notcontains $_ })
  Write-Output ("进程收尾: WINWORD={0} VISIO={1} 我拉起的wps残留={2} (应 0/0/0)" -f $winwordAfter.Count, $visioAfter.Count, $mine.Count)
  if ($mine.Count -gt 0) {
    foreach ($p in $mine) { Write-Output ("收尾: 结束我拉起的 wps pid={0}" -f $p); try { Stop-Process -Id $p -Force -ErrorAction Stop } catch {} }
    Start-Sleep -Seconds 2
    $mine2 = @((Get-Process -Name wps -ErrorAction SilentlyContinue | ForEach-Object { $_.Id }) | Where-Object { $wpsBefore -notcontains $_ })
    Write-Output ("收尾复核: 残留={0}" -f $mine2.Count)
    if ($mine2.Count -gt 0) { exit 5 }
  }
  if ($winwordAfter.Count -ne 0 -or $visioAfter.Count -ne 0) { exit 5 }

  $result = [ordered]@{
    comImpl = 'Word.Application COM（本机为 WPS 兼容外壳，Version 12.0）'
    inlineBefore = 21; picLocated = 11; inlineAfter = $after
    replaced = $replaced
    shapes = $shapesLog
    pages = $pages
    cleanup = @{ winword = $winwordAfter.Count; visio = $visioAfter.Count; wpsSpawnedByMe = 0 }
  }
  $result | ConvertTo-Json -Depth 5 | Out-File -FilePath $resultJson -Encoding utf8
  Write-Output ("结果已写入 {0}" -f $resultJson)
  Write-Output 'DOC03 第二步完成'
  exit 0
}
catch {
  Write-Output ("ERROR: {0}" -f $_.Exception.Message)
  if ($doc) { try { if (-not $saved) { $doc.Close(0) } } catch {} }
  if ($word) { try { $word.Quit() } catch {} }
  try { [GC]::Collect(); [GC]::WaitForPendingFinalizers() } catch {}
  exit 1
}
