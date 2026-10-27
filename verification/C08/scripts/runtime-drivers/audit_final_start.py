"""载荷审计摘要修复只更换C08自有后端JAR，保留已通过的静态包和网关。"""
from pathlib import Path
import datetime,hashlib,json,shutil,subprocess,time,urllib.request,zipfile
root=Path.cwd();ev=root/'verification/C08';read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
info=read(root/'verification/runtime/C08/final-review-runtime.json');oldPackage=read(ev/'package-runtime-final-review.json');run=Path(info['runRoot']);dest=run/'audit-final/backend';dest.mkdir(parents=True);jar=dest/'server.jar';shutil.copy2(Path(info['build'])/'space-target-visible-1.0.0-SNAPSHOT.jar',jar)
with zipfile.ZipFile(jar) as z:
    names=z.namelist();classes={n:int.from_bytes(z.read(n)[6:8],'big') for n in names if n.startswith('BOOT-INF/classes/') and n.endswith('.class')};assert set(classes.values())=={52}
    assert 'BOOT-INF/classes/db/migration/V14__task_catalog_snapshot.class' in names
    assert not any('V15__' in n or 'CatalogPaginationIndexTest' in n or 'CatalogPayloadWriteTest' in n or '/static/' in n or 'application-local' in n or 'application-private' in n for n in names)
ps=lambda cmd:subprocess.check_output(['powershell.exe','-NoProfile','-Command',cmd],encoding='utf-8')
ports=lambda:json.loads(ps('Get-NetTCPConnection -LocalPort 18080,18086,18087,5187,18088,5188,18089 -State Listen | Select-Object LocalAddress,LocalPort,OwningProcess | ConvertTo-Json'))
before=ports();owners={x['LocalPort']:x['OwningProcess'] for x in before};assert owners.get(18080) and owners.get(18086)
external={p:owners.get(p) for p in [18080,18086,18087,5187]};externalProcesses={str(p):json.loads(ps(f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,Name,CommandLine | ConvertTo-Json')) for p,pid in external.items() if pid}
(ev/'audit-final-external-services-before.json').write_text(json.dumps(dict(ports=before,externalProcesses=externalProcesses),ensure_ascii=False,indent=2),encoding='utf-8')
file=root/'verification/runtime/C08/backend-process.json';old=read(file);gateway=read(root/'verification/runtime/C08/gateway-process.json');assert owners[18088]==old['pid']==oldPackage['backend']['pid']==59884 and owners[5188]==gateway['pid']==oldPackage['gateway']['pid']==54384
observed=json.loads(ps(f'Get-CimInstance Win32_Process -Filter "ProcessId={old["pid"]}" | Select-Object CommandLine | ConvertTo-Json'));assert '--server.port=18088' in observed['CommandLine'] and old['argv'][old['argv'].index('-jar')+1] in observed['CommandLine'] and Path(old['runRoot']).as_posix() in observed['CommandLine']
front=Path(oldPackage['frontendRoot']);manifest={p.relative_to(front).as_posix():sha(p) for p in front.rglob('*') if p.is_file()};assert manifest==oldPackage['frontendManifest']
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {old["pid"]}'],check=True)
args=list(old['argv']);args[args.index('-jar')+1]=str(jar);p=subprocess.Popen(args,cwd=old['cwd'],stdout=(run/'audit-final-backend-stdout.log').open('wb'),stderr=(run/'audit-final-backend-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);backend=dict(old,pid=p.pid,argv=args);file.write_text(json.dumps(backend,indent=2),encoding='utf-8')
for i in range(60):
    try:
        health=json.load(urllib.request.urlopen('http://127.0.0.1:18088/api/v1/space/health'));assert health['status']=='UP'
        assert json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/health'))['status']=='UP';break
    except Exception:time.sleep(1)
else:raise RuntimeError('audit-final JAR unhealthy')
assert urllib.request.urlopen('http://127.0.0.1:5188/').read()==(front/'index.html').read_bytes()
assert json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/catalog/capabilities'))['identityMode']=='DEMO_ANONYMOUS'
original=read(ev/'planning-browser-result.json')['detail'];detail=json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/visibility/task-results/'+original['id']));assert detail['catalogSnapshotJson']==original['catalogSnapshotJson'] and detail['resultJson']==original['resultJson']
after=ports();owners={x['LocalPort']:x['OwningProcess'] for x in after};assert {p:owners.get(p) for p in external}==external and owners[18088]==backend['pid'] and owners[5188]==54384
frozen=read(ev/'audit-final-frozen.json');result=dict(oldPackage,utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),jarPath=str(jar),jarSha256=sha(jar),backend=backend,portsBefore=before,portsAfter=after,isolatedPomSha256=sha(Path(info['pom'])),sourceFingerprint=frozen['sourceFingerprint'],backendFingerprint=frozen['backendFingerprint'],frontendFingerprint=frozen['frontendFingerprint'],allProductClassMajor52=True,productClassCount=len(classes),frontendAndGatewayUnchanged=True,jarHealth=health,persistedSnapshotResultUnchanged=True)
(ev/'package-runtime-audit-final.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS audit-final standalone JAR',backend['pid'],result['jarSha256'],'static/gateway unchanged',gateway['pid'],'external current owners preserved')
