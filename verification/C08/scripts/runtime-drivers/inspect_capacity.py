from pathlib import Path
import subprocess,json,time,urllib.request
root=Path.cwd();metaFile=root/'verification/runtime/C08/capacity-process.json';meta=json.loads(metaFile.read_text());pid=meta['pid'];run=Path(meta['runRoot']);build=Path(json.loads((root/'verification/runtime/C08/runtime.json').read_text())['build']);cp=str(build/'classes')+';'+(root/'verification/runtime/C07/classpath.txt').read_text().strip();java='C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/'
subprocess.run([java+'javac.exe','-encoding','UTF-8','-source','8','-target','8','-cp',cp,'-d',str(run),str(root/'verification/runtime/C08/InspectCapacity.java')],check=True)
observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert '--server.port=18089' in observed['CommandLine'] and run.as_posix() in observed['CommandLine'];subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
subprocess.run([java+'java.exe','-cp',str(run)+';'+cp,'InspectCapacity','jdbc:h2:file:'+run.as_posix()+'/db;MODE=MySQL;DATABASE_TO_LOWER=TRUE'],check=True)
p=subprocess.Popen(meta['argv'],cwd=meta['cwd'],stdout=(run/'inspect-restart-stdout.log').open('wb'),stderr=(run/'inspect-restart-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta['pid']=p.pid;metaFile.write_text(json.dumps(meta,indent=2))
for i in range(60):
 try:print(urllib.request.urlopen('http://127.0.0.1:18089/api/v1/space/health').read().decode());break
 except Exception:time.sleep(1)
else:raise RuntimeError('not healthy after readonly inspection')
