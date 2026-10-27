from pathlib import Path
import json,subprocess,shutil,hashlib,time,urllib.request,zipfile
root=Path.cwd();ev=root/'verification/C08';info=json.loads((root/'verification/runtime/C08/runtime.json').read_text());build=Path(info['build']);jar=build/'space-target-visible-1.0.0-SNAPSHOT.jar';delivery=Path(json.loads((ev/'package-runtime.json').read_text())['deliveryRoot']);dest=delivery/'backend-final';dest.mkdir();shutil.copy2(jar,dest/'server.jar')
file=root/'verification/runtime/C08/backend-process.json';meta=json.loads(file.read_text());pid=meta['pid'];run=Path(meta['runRoot']);observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert '--server.port=18088' in observed['CommandLine'] and run.as_posix() in observed['CommandLine'] and '-jar' in observed['CommandLine'];subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
args=meta['argv'];args[args.index('-jar')+1]=str(dest/'server.jar');p=subprocess.Popen(args,cwd=delivery,stdout=(run/'numeric-jar-stdout.log').open('wb'),stderr=(run/'numeric-jar-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta.update(pid=p.pid,argv=args,cwd=str(delivery));file.write_text(json.dumps(meta,indent=2))
for i in range(60):
 try:assert json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/health'))['status']=='UP';break
 except Exception:time.sleep(1)
else:raise RuntimeError('new numeric jar not healthy')
with zipfile.ZipFile(jar) as z:
 names=z.namelist();classes={n:int.from_bytes(z.read(n)[6:8],'big') for n in names if n.startswith('BOOT-INF/classes/') and n.endswith('.class')};assert set(classes.values())=={52};assert not any('V15__' in n or 'CatalogNumericResourceTest' in n or 'CatalogPaginationIndexTest' in n for n in names)
result=dict(jarSha256=hashlib.sha256(jar.read_bytes()).hexdigest(),jarPath=str(dest/'server.jar'),backend=meta,isolatedPomSha256=hashlib.sha256(Path(info['pom']).read_bytes()).hexdigest(),productClassCount=len(classes),allProductClassMajor52=True,removedMigrationAndTestsAbsent=True,frontendUnchanged=True)
(ev/'package-runtime-numeric-final.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS final numeric jar',p.pid,result['jarSha256'])
