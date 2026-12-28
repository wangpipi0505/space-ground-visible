# DOC03 探针（只读，不保存）：枚举 WPS InlineShapes 集合全部成员的类型/ProgID/后随段文本/Range.Start
$ErrorActionPreference = 'Stop'
$docx = 'G:\5-YG\space-ground-visible\docs\可见窗口算法说明-20261228.docx'
$word = New-Object -ComObject Word.Application
$word.Visible = $false; $word.DisplayAlerts = 0
try {
  $doc = $word.Documents.Open($docx, $false, $true)   # ReadOnly=$true
  $n = $doc.InlineShapes.Count
  Write-Output ("InlineShapes={0}" -f $n)
  foreach ($i in 1..$n) {
    $s = $doc.InlineShapes.Item($i)
    $rest = $doc.Range($s.Range.End, $doc.Content.End)
    $cap = ''
    foreach ($p in $rest.Paragraphs) {
      $t = ($p.Range.Text -replace "[`r`n`a]", '').Trim()
      if ($t.Length -gt 0) { $cap = $t; if ($cap.Length -gt 30) { $cap = $cap.Substring(0,30) }; break }
    }
    $sty = ''
    try { $sty = $s.Range.Paragraphs.Item(1).Style.NameLocal } catch { $sty = '?' }
    Write-Output ("idx={0} Type={1} ProgID='{2}' Style='{3}' Start={4} 后随='{5}'" -f $i, [int]$s.Type, $s.ProgID, $sty, $s.Range.Start, $cap)
  }
  $doc.Close(0)
} finally {
  $word.Quit()
  [GC]::Collect(); [GC]::WaitForPendingFinalizers()
}
