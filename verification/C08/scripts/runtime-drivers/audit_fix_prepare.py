from pathlib import Path
import hashlib,json,shutil,subprocess
root=Path.cwd();ev=root/'verification/C08'
names=['最终冻结源码.json','源码白名单.json','证据白名单.json','实现报告.md','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json','final-review-frozen.json','证据核验.json','根代理运行产物核验.json']
for name in names:
    target=ev/('audit-fix-before-'+name);assert not target.exists();shutil.copyfile(ev/name,target)
index=Path(subprocess.check_output(['git','rev-parse','--git-path','index'],text=True).strip()).resolve();sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
baseline=dict(indexPath=str(index),indexSha256=sha(index),rootEvidenceSha256=sha(ev/'证据核验.json'),rootRuntimeEvidenceSha256=sha(ev/'根代理运行产物核验.json'),head=subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip())
(ev/'audit-fix-baseline.json').write_text(json.dumps(baseline,ensure_ascii=False,indent=2),encoding='utf-8');print('Saved audit-fix-before byte-exact snapshots; read-only index/root-evidence baseline')
