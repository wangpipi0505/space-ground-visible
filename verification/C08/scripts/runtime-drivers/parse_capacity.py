from pathlib import Path
import subprocess,json
root=Path.cwd();run=Path(json.loads((root/'verification/runtime/C08/runtime.json').read_text())['runRoot']);cap=Path(json.loads((root/'verification/runtime/C08/capacity-process.json').read_text())['runRoot'])
cp=str(run/'build/classes')+';'+(root/'verification/runtime/C07/classpath.txt').read_text().strip();java='C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/'
subprocess.run([java+'javac.exe','-encoding','UTF-8','-source','8','-target','8','-cp',cp,'-d',str(run),str(root/'verification/runtime/C08/ParseCapacity.java')],check=True)
subprocess.run([java+'java.exe','-Xmx1536m','-cp',str(run)+';'+cp,'ParseCapacity',str(cap/'c08-20000.csv')],check=True)
