# GRA02 字体专项探针：验证 Char.Font/AsianFont 的可用设置方式（保存后以 XML 求值结果为准）
$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$probeDir = Join-Path ([System.IO.Path]::GetTempPath()) ('gra02-font-' + (Get-Date -Format 'HHmmss'))
New-Item -ItemType Directory -Path $probeDir -Force | Out-Null
Write-Output ('probeDir = ' + $probeDir)

$visio = New-Object -ComObject Visio.Application
$visio.Visible = $false
$visio.AlertResponse = 1
$doc = $visio.Documents.Add('')
$page = $doc.Pages.Item(1)

# 1) doc.Fonts 中查找 YaHei 相关名称
$hit = @()
$fc = $doc.Fonts.Count
for ($i = 1; $i -le $fc; $i++) {
    $f = $doc.Fonts.Item($i)
    if ($f.Name -match 'yahei|雅黑') { $hit += ('{0} -> ID={1}' -f $f.Name, $f.ID) }
}
Write-Output ('fonts-match: ' + ($hit -join '; '))
$idByName = $null
for ($i = 1; $i -le $fc; $i++) {
    $f = $doc.Fonts.Item($i)
    if ($f.Name -ieq 'Microsoft YaHei') { $idByName = $f.ID }
}
Write-Output ('exact-id = ' + $idByName)

# 2) 四种设置方式各做一个形状
$r1 = $page.DrawRectangle(0.5, 3.9, 4.5, 3.0); $r1.Text = "FONTTOID方式"
try { $r1.Cells('Char.Font').FormulaU = 'FONTTOID("Microsoft YaHei")'; $r1.Cells('Char.AsianFont').FormulaU = 'FONTTOID("Microsoft YaHei")'; Write-Output 'FONTTOID set OK' } catch { Write-Output ('FONTTOID FAIL: ' + $_.Exception.Message) }

$r2 = $page.DrawRectangle(5.0, 3.9, 9.0, 3.0); $r2.Text = "数字ID方式"
if ($null -ne $idByName) {
    try { $r2.Cells('Char.Font').FormulaU = [string]$idByName; $r2.Cells('Char.AsianFont').FormulaU = [string]$idByName; Write-Output ('numeric set OK id=' + $idByName) } catch { Write-Output ('numeric FAIL: ' + $_.Exception.Message) }
}

$r3 = $page.DrawRectangle(0.5, 2.7, 4.5, 1.8); $r3.Text = "GUARD方式"
try { $r3.Cells('Char.Font').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'; $r3.Cells('Char.AsianFont').FormulaU = 'GUARD(FONTTOID("Microsoft YaHei"))'; Write-Output 'GUARD set OK' } catch { Write-Output ('GUARD FAIL: ' + $_.Exception.Message) }

$r4 = $page.DrawRectangle(5.0, 2.7, 9.0, 1.8); $r4.Text = "读取字体表后回填ID"
# 用 Application.ActiveDocument.Fonts 或 doc.Fonts 的 ID（若有）
if ($null -ne $idByName) { $r4.Cells('Char.Font').FormulaU = [string]$idByName }

# 求值检查（不保存）：ResultStr 返回当前求值的字体名
foreach ($r in @(@('FONTTOID', $r1), @('numeric', $r2), @('GUARD', $r3))) {
    try {
        $v1 = $r[1].Cells('Char.Font').ResultStr('')
        $v2 = $r[1].Cells('Char.AsianFont').ResultStr('')
        Write-Output ('{0}: Font={1} AsianFont={2}' -f $r[0], $v1, $v2)
    } catch { Write-Output ('{0}: ResultStr FAIL {1}' -f $r[0], $_.Exception.Message) }
}

# 3) 保存后查 XML 求值结果
$vsd = Join-Path $probeDir 'font-probe.vsdx'
[void]$doc.SaveAs($vsd)
$doc.Saved = $true
$doc.Close()
$visio.Quit()
[void][System.Runtime.InteropServices.Marshal]::ReleaseComObject($visio)

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($vsd)
$entry = $zip.Entries | Where-Object { $_.FullName -eq 'visio/pages/page1.xml' }
$sr = New-Object System.IO.StreamReader($entry.Open())
$xml = $sr.ReadToEnd()
$sr.Close(); $zip.Dispose()
foreach ($seg in @('FONTTOID方式', '数字ID方式', 'GUARD方式', '读取字体表后回填ID')) {
    $i = $xml.IndexOf($seg)
    if ($i -ge 0) {
        $j = $xml.LastIndexOf('<Cell N=', $i)
        $k = $xml.IndexOf('</Section>', $i)
        Write-Output ('--- ' + $seg + ' ---')
        Write-Output $xml.Substring([math]::Max(0, $j - 0), [math]::Min(700, $k - $j + 10))
    }
}
