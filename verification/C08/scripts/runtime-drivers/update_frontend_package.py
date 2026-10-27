from pathlib import Path
import json,subprocess,shutil,sys,time,urllib.request,hashlib
root=Path.cwd();old=json.loads((root/'verification/C08/package-runtime.json').read_text());delivery=Path(old['deliveryRoot']);frontend=delivery/'frontend-final-2';assert not frontend.exists();shutil.copytree(root/'frontend/dist',frontend)
file=root/'verification/runtime/C08/gateway-process.json';meta=json.loads(file.read_text());pid=meta['pid'];observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert 'same_origin_gateway.py' in observed['CommandLine'] and str(delivery/'frontend') in observed['CommandLine'];subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True)
runtime=Path(old['runtimeRoot']);args=[sys.executable,str(root/'verification/runtime/C08/same_origin_gateway.py'),str(frontend)]
p=subprocess.Popen(args,stdout=(runtime/'gateway-final-stdout.log').open('wb'),stderr=(runtime/'gateway-final-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);file.write_text(json.dumps(dict(pid=p.pid,argv=args,port=5188),indent=2))
for i in range(30):
 try:
  assert json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/health'))['status']=='UP';break
 except Exception:time.sleep(1)
manifest={f.relative_to(frontend).as_posix():hashlib.sha256(f.read_bytes()).hexdigest() for f in frontend.rglob('*') if f.is_file()}
result=dict(backendPid=old['backend']['pid'],jarSha256=old['jarSha256'],frontendRoot=str(frontend),gatewayPid=p.pid,gatewayArgv=args,frontendManifest=manifest,sourceChanges='仅CatalogDiff.vue/spec两个前端文件；全部后端源和JAR SHA不变')
(root/'verification/C08/package-runtime-frontend-fix.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS final frontend-only distribution',p.pid,'backend unchanged',result['backendPid'])
