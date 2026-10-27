from pathlib import Path
import shutil,hashlib,json,zipfile,subprocess,time,urllib.request,datetime,sys,socket
root=Path.cwd();buildInfo=json.loads((root/'verification/runtime/C08/runtime.json').read_text());run=Path(buildInfo['runRoot']);build=Path(buildInfo['build']);jar=build/'space-target-visible-1.0.0-SNAPSHOT.jar';assert jar.exists()
delivery=run/'delivery';delivery.mkdir(exist_ok=True);(delivery/'backend').mkdir(exist_ok=True)
if (delivery/'backend/server.jar').exists():assert hashlib.sha256(jar.read_bytes()).digest()==hashlib.sha256((delivery/'backend/server.jar').read_bytes()).digest()
else:shutil.copy2(jar,delivery/'backend/server.jar')
if not (delivery/'frontend').exists():shutil.copytree(root/'frontend/dist',delivery/'frontend')
if not (delivery/'orekit-data').exists():shutil.copytree(root/'backend/orekit-data',delivery/'orekit-data',ignore=shutil.ignore_patterns('.git'))
with zipfile.ZipFile(jar) as z:
 names=z.namelist();assert not any('V15__' in n or 'CatalogPaginationIndexTest' in n or 'CatalogResourceBoundaryTest' in n or '/static/' in n or 'application-local' in n for n in names)
 assert 'BOOT-INF/classes/db/migration/V14__task_catalog_snapshot.class' in names
 majors={n:int.from_bytes(z.read(n)[6:8],'big') for n in names if n.startswith('BOOT-INF/classes/') and n.endswith('.class')};assert set(majors.values())=={52}
def stop(meta,port):
 pid=meta['pid'];raw=subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8')
 if not raw.strip():
  with socket.socket() as probe:assert probe.connect_ex(('127.0.0.1',port))!=0,'未知进程占用端口，拒绝停止'
  return
 observed=json.loads(raw)
 assert str(port) in observed['CommandLine']
 if port==18088:assert Path(meta['runRoot']).as_posix() in observed['CommandLine']
 else:assert 'vite' in observed['CommandLine'] and '--port' in observed['CommandLine']
 subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);print('stopped owned',pid,port)
backendFile=root/'verification/runtime/C08/backend-process.json';meta=json.loads(backendFile.read_text());stop(meta,18088);stop(json.loads((root/'verification/runtime/C08/frontend-process.json').read_text()),5188);time.sleep(2)
old=meta['argv'];app=old.index('com.runisys.orbit.spacevisibility.SpaceTargetVisibleApplication');args=old[:old.index('-cp')]+['-jar',str(delivery/'backend/server.jar')]+old[app+1:]
runtime=Path(meta['runRoot']);p=subprocess.Popen(args,cwd=delivery,stdout=(runtime/'jar-stdout.log').open('wb'),stderr=(runtime/'jar-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta.update(pid=p.pid,argv=args,cwd=str(delivery));backendFile.write_text(json.dumps(meta,indent=2))
for i in range(60):
 try:
  health=json.load(urllib.request.urlopen('http://127.0.0.1:18088/api/v1/space/health'));assert health['status']=='UP';break
 except Exception:time.sleep(1)
else:raise RuntimeError('new jar unhealthy')
gatewayArgs=[sys.executable,str(root/'verification/runtime/C08/same_origin_gateway.py'),str(delivery/'frontend')]
g=subprocess.Popen(gatewayArgs,stdout=(runtime/'gateway-stdout.log').open('wb'),stderr=(runtime/'gateway-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW)
(root/'verification/runtime/C08/gateway-process.json').write_text(json.dumps(dict(pid=g.pid,argv=gatewayArgs,port=5188),indent=2))
for i in range(30):
 try:
  assert json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/health'))['status']=='UP';break
 except Exception:time.sleep(1)
assert b'root' in urllib.request.urlopen('http://127.0.0.1:5188/').read() or b'app' in urllib.request.urlopen('http://127.0.0.1:5188/').read()
manifest={f.relative_to(delivery).as_posix():hashlib.sha256(f.read_bytes()).hexdigest() for f in delivery.rglob('*') if f.is_file()}
result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),jarSha256=hashlib.sha256(jar.read_bytes()).hexdigest(),isolatedPomSha256=hashlib.sha256(Path(buildInfo['pom']).read_bytes()).hexdigest(),deliveryRoot=str(delivery),runtimeRoot=str(runtime),backend=meta,gatewayPid=g.pid,gatewayArgv=gatewayArgs,jarHealth=health,allProductClassMajor52=True,productClassCount=len(majors),removedMigrationAndTestsAbsent=True,manifest=manifest)
(root/'verification/C08/package-runtime.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS actual standalone jar',p.pid,'same-origin gateway',g.pid,'jarSHA',result['jarSha256'],flush=True)
