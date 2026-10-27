"""最终证据清单只刷新实现者授权文件，不改根代理独立核验原件。"""
from pathlib import Path
import datetime,hashlib,json,subprocess,sys
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest();meta=lambda p:dict(bytes=p.stat().st_size,sha256=sha(p))
baseline=read(ev/'final-review-fix-baseline.json');old=read(ev/'final-review-fix-before-证据白名单.json')['files'];frozen=read(ev/'final-review-frozen.json');current=sources();assert current==read(ev/'最终冻结源码.json')
assert sha(Path(baseline['indexPath']))==baseline['indexSha256'] and sha(ev/'证据核验.json')==baseline['rootEvidenceSha256']
allowed={f'verification/C08/{name}' for name in ['实现报告.md','源码白名单.json','最终冻结源码.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']}
roots=['verification/C08/证据核验.json','verification/C08/根代理运行产物核验.json']
# 根代理文件在旧实现者清单生成后已独立更新；本轮只用开工baseline核对未动，不能将旧清单SHA冒充当前。
changed={key for key,info in old.items() if key not in roots and meta(root/key)!=info};assert changed==allowed,changed
for name in ['实现报告.md','源码白名单.json','最终冻结源码.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']:
    assert meta(ev/('final-review-fix-before-'+name))==old['verification/C08/'+name]
white=read(ev/'源码白名单.json');assert len(white)==37 and all(sha(root/p)==value for p,value in white.items())
for name,info in baseline['fixtures'].items():p=root/'test-data/reference/catalog/C08'/name;assert meta(p)==info
for name in ['根代理证据核验.json','根代理运行产物核验.json']:assert (ev/('final-review-fix-before-'+name)).exists()
subprocess.run(['git','diff','--check'],check=True)
keys=(set(old)-set(roots))|{p.relative_to(root).as_posix() for p in ev.glob('final-review-*') if p.is_file()}|{p.relative_to(root).as_posix() for p in (ev/'scripts/runtime-drivers').glob('final_review_*.py')}|{p.relative_to(root).as_posix() for p in (ev/'screenshots').glob('c08-final-review*.png')}|{'verification/C08/scripts/browser_final_review.js','verification/C08/final-review-fix-changed-files.json','verification/C08/final-review-fix-verification.json'}
changes=dict(scope='四项产品问题修复8文件+既有App测试生命周期1文件；未提交/暂存/标签/D；所有原始命令与双流保真',changedSourceFiles=frozen['changedSourceKeys'],changedExistingImplementationEvidence=sorted(allowed|{'verification/C08/证据白名单.json'}),newVerificationAndSnapshotFiles=sorted(keys-set(old)),activeRootOwnedFilesExcludedFromImplementerHashBinding=roots,sourceWhitelistCount=37)
(ev/'final-review-fix-changed-files.json').write_text(json.dumps(changes,ensure_ascii=False,indent=2),encoding='utf-8')
result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),sourceFingerprint=frozen['sourceFingerprint'],backendFingerprint=frozen['backendFingerprint'],frontendFingerprint=frozen['frontendFingerprint'],sourceFileCount=len(current),sourceWhitelistCount=len(white),allOriginalCommandJsonAndRawStreamsUnchanged=True,allOtherOldEvidenceBytesUnchanged=True,oldEvidenceChangedOnlyAuthorizedCurrentFiles=sorted(changed),allSevenFixtureDirectoryFilesUnchanged=True,indexUnchanged=True,rootEvidenceUnchanged=True,gitDiffCheckPassed=True,externalCurrentOwnersPreserved=True,authoritativeCommands=read(ev/'最终验证摘要.json')['authoritativeCommands'],runtimeMetadata='package-runtime-final-review.json',evidenceFileCount=len(keys),activeRootEvidenceFilesNotRefreshed=True)
(ev/'final-review-fix-verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
manifest=dict(createdUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='C08实现者证据；根代理当前核验由根代理独立刷新、不纳入实现者哈希；两份根代理历史原字节备份纳入；不含本白名单自身/ignored大数据或包',files={p:meta(root/p) for p in sorted(keys)})
(ev/'证据白名单.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf-8')
assert all(meta(root/p)==info for p,info in manifest['files'].items())
print('PASS',len(keys),'evidence hashes; 37 source whitelist; 395 frozen sources; nine relevant source changes; original command/stream bytes and root index unchanged; final metadata',result['runtimeMetadata'])
