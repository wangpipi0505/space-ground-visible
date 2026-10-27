from pathlib import Path
import datetime,hashlib,json,shutil,subprocess,sys,time,urllib.request,zipfile
root=Path.cwd();ev=root/'verification/C08';read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
info=read(root/'verification/runtime/C08/final-review-runtime.json');run=Path(info['runRoot']);delivery=run/'delivery';delivery.mkdir(exist_ok=True);(delivery/'backend').mkdir(exist_ok=True)
jar=delivery/'backend/server.jar';built=Path(info['build'])/'space-target-visible-1.0.0-SNAPSHOT.jar'
if jar.exists():assert sha(jar)==sha(built)
else:shutil.copy2(built,jar)
front=delivery/'frontend'
manifest=lambda folder:{p.relative_to(folder).as_posix():sha(p) for p in folder.rglob('*') if p.is_file()}
if front.exists():assert manifest(front)==manifest(root/'frontend/dist')
else:shutil.copytree(root/'frontend/dist',front)
if not (delivery/'orekit-data').exists():shutil.copytree(root/'backend/orekit-data',delivery/'orekit-data',ignore=shutil.ignore_patterns('.git'))
with zipfile.ZipFile(jar) as z:
    names=z.namelist();classes={n:int.from_bytes(z.read(n)[6:8],'big') for n in names if n.startswith('BOOT-INF/classes/') and n.endswith('.class')}
    assert set(classes.values())=={52}
    assert 'BOOT-INF/classes/db/migration/V14__task_catalog_snapshot.class' in names
    assert not any('V15__' in n or 'CatalogPaginationIndexTest' in n or 'CatalogNumericResourceTest' in n or 'CatalogPayloadWriteTest' in n or '/static/' in n or 'application-local' in n or 'application-private' in n for n in names)
ps=lambda cmd:subprocess.check_output(['powershell.exe','-NoProfile','-Command',cmd],encoding='utf-8')
ports=lambda:json.loads(ps('Get-NetTCPConnection -LocalPort 18080,18086,18087,5187,18088,5188,18089 -State Listen | Select-Object LocalAddress,LocalPort,OwningProcess | ConvertTo-Json'))
before=ports();owners={x['LocalPort']:x['OwningProcess'] for x in before};assert owners.get(18080) and owners.get(18086)
externalOwners={port:owners.get(port) for port in [18080,18086,18087,5187]}
externalProcesses={str(port):json.loads(ps(f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,Name,CommandLine | ConvertTo-Json')) for port,pid in externalOwners.items() if pid}
# 外部服务可由用户重启；只按当前实际拥有者快照保护，不把失效的历史PID当成可停止身份。
(ev/'final-review-external-services-before.json').write_text(json.dumps(dict(ports=before,externalProcesses=externalProcesses),ensure_ascii=False,indent=2),encoding='utf-8')
backendFile=root/'verification/runtime/C08/backend-process.json';old=read(backendFile);gatewayFile=root/'verification/runtime/C08/gateway-process.json';gateway=read(gatewayFile)
assert owners[18088]==old['pid'] and owners[5188]==gateway['pid']
observed=json.loads(ps(f'Get-CimInstance Win32_Process -Filter "ProcessId={old["pid"]}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'))
assert '--server.port=18088' in observed['CommandLine'] and '-jar' in observed['CommandLine'] and str(Path(old['runRoot']).as_posix()) in observed['CommandLine']
assert old['argv'][old['argv'].index('-jar')+1] in observed['CommandLine']
observedGateway=json.loads(ps(f'Get-CimInstance Win32_Process -Filter "ProcessId={gateway["pid"]}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'))
assert 'same_origin_gateway.py' in observedGateway['CommandLine'] and gateway['argv'][-1] in observedGateway['CommandLine']
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {old["pid"]}'],check=True)
args=list(old['argv']);args[args.index('-jar')+1]=str(jar)
p=subprocess.Popen(args,cwd=delivery,stdout=(run/'backend-stdout.log').open('wb'),stderr=(run/'backend-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW)
backend=dict(old,pid=p.pid,argv=args,cwd=str(delivery));backendFile.write_text(json.dumps(backend,indent=2),encoding='utf-8')
for i in range(60):
    try:
        health=json.load(urllib.request.urlopen('http://127.0.0.1:18088/api/v1/space/health'));assert health['status']=='UP';break
    except Exception:time.sleep(1)
else:raise RuntimeError('new final review JAR unhealthy')
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {gateway["pid"]}'],check=True)
gatewayArgs=[sys.executable,str(root/'verification/runtime/C08/same_origin_gateway.py'),str(front)]
g=subprocess.Popen(gatewayArgs,stdout=(run/'gateway-stdout.log').open('wb'),stderr=(run/'gateway-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW)
gateway=dict(pid=g.pid,argv=gatewayArgs,port=5188);gatewayFile.write_text(json.dumps(gateway,indent=2),encoding='utf-8')
for i in range(30):
    try:
        assert urllib.request.urlopen('http://127.0.0.1:5188/').read()==(front/'index.html').read_bytes()
        caps=json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/catalog/capabilities'));assert caps['identityMode']=='DEMO_ANONYMOUS';break
    except Exception:time.sleep(1)
else:raise RuntimeError('same origin final static package unhealthy')
after=ports();owners={x['LocalPort']:x['OwningProcess'] for x in after};assert {port:owners.get(port) for port in externalOwners}==externalOwners and owners[18088]==p.pid and owners[5188]==g.pid
frozen=read(ev/'final-review-frozen.json');result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),jarPath=str(jar),jarSha256=sha(jar),isolatedPomPath=info['pom'],isolatedPomSha256=sha(Path(info['pom'])),deliveryRoot=str(delivery),runtimeRoot=str(run),dataRoot=old['runRoot'],backend=backend,gateway=gateway,frontendRoot=str(front),frontendManifest={f.relative_to(front).as_posix():sha(f) for f in front.rglob('*') if f.is_file()},productClassCount=len(classes),allProductClassMajor52=True,removedMigrationAndTestsAbsent=True,jarHealth=health,identityMode=caps['identityMode'],portsBefore=before,portsAfter=after,sourceFingerprint=frozen['sourceFingerprint'],backendFingerprint=frozen['backendFingerprint'],frontendFingerprint=frozen['frontendFingerprint'])
(ev/'package-runtime-final-review.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS new independent JAR/static; preserved original PIDs; new own PIDs',p.pid,g.pid,'jar SHA',result['jarSha256'])
