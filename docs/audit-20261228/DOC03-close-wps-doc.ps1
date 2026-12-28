# DOC03 辅助：关闭 WPS 中打开的目标算法说明 docx（Saved=True 才允许关闭；不退出 WPS、不动其他文档）
$ErrorActionPreference = 'Stop'
$target = 'G:\5-YG\space-ground-visible\docs\可见窗口算法说明-20261228.docx'
$app = [System.Runtime.InteropServices.Marshal]::GetActiveObject('KWPS.Application')
$doc = $null
foreach ($d in $app.Documents) { if ($d.FullName -eq $target) { $doc = $d } }
if (-not $doc) { Write-Output 'NOT-OPEN-IN-WPS'; exit 0 }
Write-Output ("before: FullName={0} Saved={1} ReadOnly={2}" -f $doc.FullName, $doc.Saved, $doc.ReadOnly)
if (-not $doc.Saved) { Write-Output 'ABORT: 文档有未保存修改，不做关闭'; exit 2 }
$doc.Close(0)   # 0 = wdDoNotSaveChanges；Saved=True 时无内容丢失
Write-Output 'closed in WPS'
Start-Sleep -Milliseconds 500
try { $s = [System.IO.File]::Open($target,'Open','ReadWrite','ReadWrite'); $s.Close(); Write-Output 'WRITE-OPEN: free now' }
catch { Write-Output ('WRITE-OPEN still blocked: ' + $_.Exception.Message); exit 3 }
