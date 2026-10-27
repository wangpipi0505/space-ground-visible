"""C08单项独审P2的专用核验：六输入+来源说明共七文件，只核字节与模块绑定，不运行产品测试。"""
from pathlib import Path
import datetime, hashlib, json, shutil, subprocess, sys, tempfile
from run_command import ROOT, sources

ev=ROOT/'verification/C08';folder=ROOT/'test-data/reference/catalog/C08'
read=lambda path:json.loads(path.read_text(encoding='utf-8'))
sha=lambda path:hashlib.sha256(path.read_bytes()).hexdigest()
finger=lambda values:hashlib.sha256(json.dumps(values,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
baseline=read(ev/'provenance-fix-baseline.json');inventory=read(ev/'provenance-fix-inventory.json')
declared=json.loads((folder/'来源与校验.md').read_text(encoding='utf-8').split('```json\n',1)[1].split('\n```',1)[0])
assert len(list(folder.iterdir()))==7 and len(declared['finalDelivery'])==6
actual={}
for file in sorted(folder.iterdir()):
    data=file.read_bytes();row=dict(bytes=len(data),sha256=sha(file),utf8Bom=data.startswith(b'\xef\xbb\xbf'))
    if file.suffix!='.xlsx':
        data.decode('utf-8');assert b'\r' not in data and not row['utf8Bom'];row['lineEndings']='LF'
    else:row['lineEndings']='binary'
    actual[file.name]=row
    if file.name=='来源与校验.md':continue
    assert row==declared['finalDelivery'][file.name]
    assert row['sha256']==baseline['directoryBefore'][file.name]['sha256'] and row['bytes']==baseline['directoryBefore'][file.name]['bytes']
    historical=data
    if declared['historicalUpload'][file.name]['lineEndings']=='CRLF':historical=data.replace(b'\n',b'\r\n')
    if declared['historicalUpload'][file.name]['utf8Bom']:historical=b'\xef\xbb\xbf'+historical
    old=declared['historicalUpload'][file.name]
    assert len(historical)==old['bytes'] and hashlib.sha256(historical).hexdigest()==old['sha256']
    assert old==inventory[file.name]['historicalUpload'] and inventory[file.name]['persistedUploadMetadata']

# 只在Temp复制件中制造一处错误SHA，验证冻结预检会拒绝过期来源表；不改仓库夹具，也不进入格式化分支。
with tempfile.TemporaryDirectory(prefix='space-c08-provenance-check-') as temporary:
    fixture=Path(temporary)/'test-data/reference/catalog/C08';shutil.copytree(folder,fixture)
    note=fixture/'来源与校验.md';text=note.read_text(encoding='utf-8');text=text.replace(declared['finalDelivery']['c08-satellite.csv']['sha256'],'0'*64)
    note.write_text(text,encoding='utf-8',newline='\n')
    result=subprocess.run([sys.executable,'-X','utf8','-B',str(ev/'scripts/runtime-drivers/freeze.py'),'--check-fixtures-only'],cwd=temporary,capture_output=True)
    assert result.returncode!=0 and '长度/SHA'.encode() in result.stderr
    negative=dict(exitCode=result.returncode,stderrSha256=hashlib.sha256(result.stderr).hexdigest(),rejectedStaleManifest=True,onlyTemporaryCopyModified=True)

old=read(ev/'provenance-fix-before-最终冻结源码.json');current=sources()
backend=lambda values:{key:value for key,value in values.items() if key.startswith('backend/')}
frontend=lambda values:{key:value for key,value in values.items() if key.startswith('frontend/')}
assert backend(old)==backend(current) and frontend(old)==frontend(current)
assert [key for key in current if old.get(key)!=current[key]]==['test-data/reference/catalog/C08/来源与校验.md']
runtime=read(ev/'最终运行交接.json');package=read(ev/'package-runtime-numeric-final.json')
assert finger(backend(current))==runtime['backendFingerprint'] and finger(frontend(current))==runtime['frontendFingerprint']
assert sha(Path(package['jarPath']))==package['jarSha256']
static=Path(runtime['frontendRoot']);assert {p.relative_to(static).as_posix():sha(p) for p in static.rglob('*') if p.is_file()}==runtime['frontendManifest']
assert sha(Path(baseline['indexPath']))==baseline['indexSha256']
assert sha(ev/'证据核验.json')==baseline['rootEvidenceSha256']

# 只更新用户指定的当前源白名单/冻结映射，原始命令及原产物交接JSON保留，模块消费关系未变。
white=read(ev/'provenance-fix-before-源码白名单.json')
white={path:sha(ROOT/path) for path in white}
(ev/'源码白名单.json').write_text(json.dumps(white,ensure_ascii=False,indent=2),encoding='utf-8')
(ev/'最终冻结源码.json').write_text(json.dumps(current,ensure_ascii=False,indent=2),encoding='utf-8')
result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='仅来源说明/冻结驱动修复，无产品全套或容量重跑',directoryFiles=actual,inputFileCount=6,directoryFileCount=7,allSixInputBytesUnchanged=True,historicalVariantsReconstructedOnlyInMemory=True,persistedMetadataEvidence='provenance-fix-history-response.bin',freezeCheckMode='--check-fixtures-only',staleManifestNegativeCheck=negative,previousSourceFingerprint=finger(old),currentSourceFingerprint=finger(current),backendFingerprint=finger(backend(current)),frontendFingerprint=finger(frontend(current)),backendFrontendModuleHashesUnchanged=True,jarSha256=package['jarSha256'],jarUnchanged=True,staticManifestUnchanged=True,indexSha256=baseline['indexSha256'],indexUnchanged=True,rootEvidenceSha256=baseline['rootEvidenceSha256'],rootEvidenceUnchanged=True,changedSourceMappingKeys=['test-data/reference/catalog/C08/来源与校验.md'])
(ev/'provenance-fix-verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
print('PASS seven directory files; six input bytes/history SHA/BOM; stale-table rejection; source/module/JAR/static/index/root-evidence bindings; no product or capacity rerun')
