from pathlib import Path
import json,subprocess,sys
root=Path.cwd();info=json.loads((root/'verification/runtime/C08/runtime.json').read_text());run=Path(info['runRoot']);cp=str(Path(info['build'])/'classes')+';'+(root/'verification/runtime/C07/classpath.txt').read_text().strip();java='C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/'
subprocess.run([java+'javac.exe','-encoding','UTF-8','-cp',cp,'-d',str(run),str(root/'verification/runtime/C08/NumericBoundaryProbe.java')],check=True)
for value in ['1e1000000000','1e-1000000000']:
 try:
  r=subprocess.run([java+'java.exe','-Xms32m','-Xmx128m','-cp',str(run)+';'+cp,'com.runisys.orbit.spacevisibility.api.space.catalog.NumericBoundaryProbe',value],timeout=10,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
  print('INPUT',value,'EXIT',r.returncode);sys.stdout.buffer.write(r.stdout);sys.stderr.buffer.write(r.stderr);sys.stdout.flush()
  assert r.returncode==0,'按实际异常结果判断，不预设OOM'
 except subprocess.TimeoutExpired as e:
  print('CONTROLLED_TIMEOUT',value);raise
