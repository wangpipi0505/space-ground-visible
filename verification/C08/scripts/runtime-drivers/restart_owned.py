from pathlib import Path
import sys,json,subprocess,time,urllib.request
root=Path.cwd();name=sys.argv[1];assert name in ('backend','capacity')
file=root/f'verification/runtime/C08/{name}-process.json';meta=json.loads(file.read_text());pid=meta['pid'];port=18088 if name=='backend' else 18089;run=Path(meta['runRoot'])
observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert f'--server.port={port}' in observed['CommandLine'] and run.as_posix() in observed['CommandLine'];print('verified owned',pid)
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
p=subprocess.Popen(meta['argv'],cwd=meta['cwd'],stdout=(run/'latest-stdout.log').open('ab'),stderr=(run/'latest-stderr.log').open('ab'),creationflags=subprocess.CREATE_NO_WINDOW);meta['pid']=p.pid;file.write_text(json.dumps(meta,indent=2));print('new pid',p.pid,flush=True)
for i in range(60):
 try:
  print(urllib.request.urlopen(f'http://127.0.0.1:{port}/api/v1/space/health').read().decode());break
 except Exception:time.sleep(1)
else:raise RuntimeError('unhealthy')
