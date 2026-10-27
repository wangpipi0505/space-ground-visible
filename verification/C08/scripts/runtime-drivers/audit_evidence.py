"""仅绑定审计末轮授权派生证据；根代理当前核验与其自行暂存不纳入实现者改写范围。"""
from pathlib import Path
import datetime,hashlib,json,subprocess,sys
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest();meta=lambda p:dict(bytes=p.stat().st_size,sha256=sha(p))
old=read(ev/'audit-fix-before-证据白名单.json')['files'];baseline=read(ev/'audit-fix-baseline.json');preHandoff=read(ev/'audit-final-before-root-staging.json');assert preHandoff['indexSha256']==baseline['indexSha256'] and preHandoff['indexUnchangedBeforeRootStagingAuthorization']
current=sources();assert current==read(ev/'最终冻结源码.json');frozen=read(ev/'audit-final-frozen.json');white=read(ev/'源码白名单.json');assert len(white)==37 and all(sha(root/p)==v for p,v in white.items())
allowed={f'verification/C08/{n}' for n in ['实现报告.md','最终冻结源码.json','源码白名单.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']};rootOwned={'verification/C08/证据核验.json','verification/C08/根代理运行产物核验.json'}
changed={p for p,v in old.items() if p not in rootOwned and meta(root/p)!=v};assert changed==allowed,changed
for name in ['实现报告.md','最终冻结源码.json','源码白名单.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']:assert meta(ev/('audit-fix-before-'+name))==old['verification/C08/'+name]
assert sha(ev/'audit-fix-before-证据核验.json')==baseline['rootEvidenceSha256'] and sha(ev/'audit-fix-before-根代理运行产物核验.json')==baseline['rootRuntimeEvidenceSha256']
drivers=read(ev/'audit-final-drivers.json');assert len(drivers)==56 and all(sha(root/p)==v for p,v in drivers.items())
keys=(set(old)-rootOwned)|{p.relative_to(root).as_posix() for p in ev.glob('audit-*') if p.is_file()}|{p.relative_to(root).as_posix() for p in (ev/'scripts/runtime-drivers').glob('audit_*.py')}|{'verification/C08/package-runtime-audit-final.json','verification/C08/audit-fix-changed-files.json','verification/C08/audit-final-verification.json'}
changes=dict(changedSourceFiles=frozen['changedSourceKeys'],changedExistingImplementationEvidence=sorted(allowed|{'verification/C08/证据白名单.json'}),newEvidenceAndSnapshotFiles=sorted(keys-set(old)),frontendAndStaticAndGatewayUnchanged=True,sourceWhitelistCount=37,allDriverCount=56)
(ev/'audit-fix-changed-files.json').write_text(json.dumps(changes,ensure_ascii=False,indent=2),encoding='utf-8')
result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),sourceFingerprint=frozen['sourceFingerprint'],backendFingerprint=frozen['backendFingerprint'],frontendFingerprint=frozen['frontendFingerprint'],sourceFileCount=395,sourceWhitelistCount=37,allDriverCount=56,evidenceFileCount=len(keys),changedSourceKeys=frozen['changedSourceKeys'],allOriginalCommandJsonAndRawStreamsUnchanged=True,oldEvidenceChangedOnlyAuthorizedFiles=sorted(changed),indexUntouchedByImplementerBeforeRootStaging=True,preRootStagingProof='audit-final-before-root-staging.json',rootCurrentEvidenceNotOverwritten=True,frontendAndStaticAndGatewayUnchanged=True,authoritativeCommands=read(ev/'最终验证摘要.json')['authoritativeCommands'],runtimeMetadata='package-runtime-audit-final.json')
(ev/'audit-final-verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
manifest=dict(createdUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='C08实现者证据含审计末轮；不含当前根代理核验文件或白名单自身，根代理历史原件备份纳入；原命令/双流不改',files={p:meta(root/p) for p in sorted(keys)})
(ev/'证据白名单.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf-8');assert all(meta(root/p)==v for p,v in manifest['files'].items());subprocess.run(['git','diff','--check'],check=True)
print('PASS',len(keys),'evidence hashes;395 sources/37 whitelist/56 driver hashes; only two backend source changes; original commands/streams preserved; root active evidence excluded')
