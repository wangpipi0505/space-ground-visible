from pathlib import Path
import subprocess,json,os,sys,time,urllib.request,socket
root=Path.cwd(); info=json.loads((root/'verification/runtime/C08/runtime.json').read_text()); run=Path(info['runRoot'])
cp=(root/'verification/runtime/C07/classpath.txt').read_text().strip()
# 移除测试依赖以外的主类仅从本轮隔离构建读取；不触碰正在使用的主target/JAR。
args=['C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/java.exe','-Xms256m','-Xmx1536m']
args+=['-jar',sys.argv[1]] if len(sys.argv)>1 else ['-cp',str(run/'build/classes')+';'+cp,'com.runisys.orbit.spacevisibility.SpaceTargetVisibleApplication']
args+=['--server.address=127.0.0.1','--server.port=18088','--spring.profiles.active=demo','--space.catalog.import.enabled=true','--space.catalog.demo-allow-anonymous-write=true','--spring.datasource.url=jdbc:h2:file:'+run.as_posix()+'/db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1','--spring.datasource.username=sa','--spring.datasource.password=','--spring.datasource.driver-class-name=org.h2.Driver','--space.catalog.import.storage-root='+run.as_posix()+'/catalog','--ballistic.files.root='+run.as_posix()+'/ballistic','--spring.servlet.multipart.location='+run.as_posix(), '--logging.file.name='+run.as_posix()+'/server.log']
p=subprocess.Popen(args,cwd=root/'backend',stdout=(run/'server-stdout.log').open('ab'),stderr=(run/'server-stderr.log').open('ab'),creationflags=subprocess.CREATE_NO_WINDOW)
meta={'pid':p.pid,'argv':args,'cwd':str(root/'backend'),'runRoot':str(run)}
(root/'verification/runtime/C08/backend-process.json').write_text(json.dumps(meta,indent=2)); print('backend PID',p.pid,'root',run,flush=True)
for i in range(90):
 try:
  with urllib.request.urlopen('http://127.0.0.1:18088/api/v1/space/health') as r: print(r.read().decode());break
 except Exception:time.sleep(1)
else:raise RuntimeError('not healthy')
env=dict(os.environ,VITE_DEV_API_TARGET='http://127.0.0.1:18088')
with socket.socket() as probe: vite_exists=probe.connect_ex(('127.0.0.1',5188))==0
if len(sys.argv)==1 and not vite_exists:
 v=subprocess.Popen(['C:/Program Files/nodejs/node.exe',str(root/'frontend/node_modules/vite/bin/vite.js'),'--host','127.0.0.1','--port','5188','--strictPort'],cwd=root/'frontend',env=env,stdout=(run/'vite-stdout.log').open('ab'),stderr=(run/'vite-stderr.log').open('ab'),creationflags=subprocess.CREATE_NO_WINDOW)
 (root/'verification/runtime/C08/frontend-process.json').write_text(json.dumps({'pid':v.pid,'port':5188,'runRoot':str(run)},indent=2));print('vite',v.pid)
