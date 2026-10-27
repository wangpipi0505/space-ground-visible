from pathlib import Path
import json,hashlib,urllib.request,subprocess,shutil,datetime,sys
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
current=sources();frozen=json.loads((ev/'最终冻结源码.json').read_text());assert current==frozen
finger=lambda data:hashlib.sha256(json.dumps(data,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
backend=lambda data:{k:v for k,v in data.items() if k.startswith('backend/')}
frontend=lambda data:{k:v for k,v in data.items() if k.startswith('frontend/')}
modules={};labels=['numeric-final-java8-full','numeric-final-isolated-package','numeric-final-capacity-sample','fix2-final-frontend-test','fix2-final-frontend-build']
for label in labels:
 m=json.loads((ev/(label+'-command.json')).read_text());assert m['exitCode']==0 and m['sourcesUnchanged']
 select=frontend if 'frontend' in label else backend
 assert select(m['sourcesAfter'])==select(current),label
 modules[label]=dict(exitCode=m['exitCode'],startUtc=m['startUtc'],endUtc=m['endUtc'],elapsedSeconds=m['elapsedSeconds'],relevantModuleShaMatchesFinal=True)
old=json.loads((ev/'初轮冻结源码.json').read_text());beforeNumeric=json.loads((ev/'数值修复前冻结源码.json').read_text());assert frontend(beforeNumeric)==frontend(current)
meta=json.loads((root/'verification/runtime/C08/backend-process.json').read_text());gateway=json.loads((root/'verification/runtime/C08/gateway-process.json').read_text());original=json.loads((ev/'planning-browser-result.json').read_text())['detail'];history=json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/visibility/task-results/'+original['id']));assert history['catalogSnapshotJson']==original['catalogSnapshotJson'] and history['resultJson']==original['resultJson']
caps=json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/catalog/capabilities'));assert caps['identityMode']=='DEMO_ANONYMOUS'
front=Path(gateway['argv'][-1]);httpIndex=urllib.request.urlopen('http://127.0.0.1:5188/').read();assert httpIndex==front.joinpath('index.html').read_bytes()
frontManifest={p.relative_to(front).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in front.rglob('*') if p.is_file()}
assert frontManifest=={p.relative_to(root/'frontend/dist').as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in (root/'frontend/dist').rglob('*') if p.is_file()}
ports=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command','Get-NetTCPConnection -LocalPort 18080,18086,18087,5187,18088,5188,18089 -State Listen | Select-Object LocalAddress,LocalPort,OwningProcess | ConvertTo-Json'],encoding='utf-8'))
owners={x['LocalPort']:x['OwningProcess'] for x in ports};assert owners[18080]==25384 and owners[18086]==31456 and owners[18088]==meta['pid'] and owners[5188]==gateway['pid']
summary=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),sourceFingerprint=finger(current),backendFingerprint=finger(backend(current)),frontendFingerprint=finger(frontend(current)),moduleEvidence=modules,backendUnchangedSinceFirstFreeze=False,frontendUnchangedSinceNumericFix=True,backendChangedByNumericFix=[p for p in current if p.startswith('backend/') and beforeNumeric.get(p)!=current[p]],frontendChangedAfterFirstFreeze=[p for p in current if p.startswith('frontend/') and old.get(p)!=current[p]],backend=meta,gateway=gateway,frontendRoot=str(front),frontendManifest=frontManifest,ports=ports,persistedSnapshotResultUnchanged=True,readOnlyProductionStillClosedByTest=True)
(ev/'最终运行交接.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
# 原始截图移入证据目录，保留output原文件；运行数据/二进制包与本地配置不进入白名单。
for p in (root/'output/playwright').glob('c08-*.png'):shutil.copy2(p,ev/'screenshots'/p.name)
drivers=ev/'scripts/runtime-drivers';drivers.mkdir(exist_ok=True)
for p in (root/'verification/runtime/C08').iterdir():
 if p.suffix in ('.py','.java') and p.name not in ('final_delivery_check.py',):shutil.copy2(p,drivers/p.name)
subprocess.run(['git','diff','--check'],check=True)
print('PASS final bytes/module bindings; preserved original PIDs; final jar/static/snapshot; source fingerprint',summary['sourceFingerprint'])
