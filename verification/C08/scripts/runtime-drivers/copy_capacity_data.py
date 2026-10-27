from pathlib import Path
import subprocess,json,time,urllib.request
root=Path.cwd();file=root/'verification/runtime/C08/capacity-process.json';meta=json.loads(file.read_text());pid=meta['pid'];run=Path(meta['runRoot']);source=json.loads((root/'verification/runtime/C08/capacity-experimental-process.json').read_text());old=Path(source['runRoot']);java='C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/';h2='C:/Users/Administrator/.m2/repository/com/h2database/h2/1.4.200/h2-1.4.200.jar'
subprocess.run([java+'javac.exe','-encoding','UTF-8','-source','8','-target','8','-cp',h2,'-d',str(run),str(root/'verification/runtime/C08/CopyCapacityData.java')],check=True)
observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'));assert '--server.port=18089' in observed['CommandLine'] and run.as_posix() in observed['CommandLine']
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
url=lambda folder:'jdbc:h2:file:'+folder.as_posix()+'/db;MODE=MySQL;DATABASE_TO_LOWER=TRUE'
subprocess.run([java+'java.exe','-Xmx1536m','-cp',str(run)+';'+h2,'CopyCapacityData',url(old),url(run)],check=True)
p=subprocess.Popen(meta['argv'],cwd=meta['cwd'],stdout=(run/'copy-restart-stdout.log').open('wb'),stderr=(run/'copy-restart-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta['pid']=p.pid;file.write_text(json.dumps(meta,indent=2));print('restarted',p.pid,flush=True)
for i in range(60):
 try:print(urllib.request.urlopen('http://127.0.0.1:18089/api/v1/space/health').read().decode());break
 except Exception:time.sleep(1)
else:raise RuntimeError('unhealthy')
