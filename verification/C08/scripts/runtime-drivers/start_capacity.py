from pathlib import Path
import json,tempfile,subprocess,time,urllib.request,socket
root=Path.cwd();source=json.loads((root/'verification/runtime/C08/backend-process.json').read_text());run=Path(tempfile.mkdtemp(prefix='space-c08-capacity-'))
with socket.socket() as probe: assert probe.connect_ex(('127.0.0.1',18089))!=0, '18089必须先核对旧进程并释放'
args=[a.replace(source['runRoot'].replace('\\','/'),run.as_posix()).replace('--server.port=18088','--server.port=18089') for a in source['argv']]
build=json.loads((root/'verification/runtime/C08/runtime.json').read_text())['build']
args[args.index('-cp')+1]=str(Path(build)/'classes')+';'+(root/'verification/runtime/C07/classpath.txt').read_text().strip()
p=subprocess.Popen(args,cwd=source['cwd'],stdout=(run/'stdout.log').open('wb'),stderr=(run/'stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW)
meta={'pid':p.pid,'argv':args,'runRoot':str(run),'cwd':source['cwd']};(root/'verification/runtime/C08/capacity-process.json').write_text(json.dumps(meta,indent=2));print('capacity',p.pid,run,flush=True)
for i in range(60):
 try:
  print(urllib.request.urlopen('http://127.0.0.1:18089/api/v1/space/health').read().decode());break
 except Exception:time.sleep(1)
else:raise RuntimeError('capacity service unhealthy')
