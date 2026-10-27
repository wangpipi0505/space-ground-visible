from pathlib import Path
import hashlib,json,shutil,subprocess
root=Path.cwd();ev=root/'verification/C08'
names=['最终冻结源码.json','源码白名单.json','证据白名单.json','实现报告.md','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json','provenance-fix-verification.json']
for name in names:
    target=ev/('final-review-fix-before-'+name)
    assert not target.exists(),str(target)
    shutil.copyfile(ev/name,target)
index=Path(subprocess.check_output(['git','rev-parse','--git-path','index'],text=True).strip()).resolve()
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
result=dict(candidate='657ae0182ced342cafd0cec0df1db04b94814478',indexPath=str(index),indexSha256=sha(index),rootEvidenceSha256=sha(ev/'证据核验.json'),head=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),fixtures={p.name:dict(bytes=p.stat().st_size,sha256=sha(p)) for p in (root/'test-data/reference/catalog/C08').iterdir() if p.is_file()})
(ev/'final-review-fix-baseline.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
print('Saved byte-exact final-review-fix-before snapshots and read-only index/HEAD/fixtures baseline')
