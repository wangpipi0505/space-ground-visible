"""C08真实中断：仅按已核对PID/loopback/Temp根停止本轮demo，重启后检查终态与冻结快照。"""
from http_acceptance import *
import subprocess
guard();metaFile=ROOT/'verification/runtime/C08/backend-process.json';meta=json.loads(metaFile.read_text());pid=meta['pid'];run=Path(meta['runRoot']);original=json.loads((EV/'planning-browser-result.json').read_text())['detail']
# 两个实际执行中的工作均通过真实HTTP创建；不使用伪造数据库非终态冒充实际中断。
planning=json.loads((EV/'planning-browser-result.json').read_text())['taskRequest'];planning.update(startTime='2026-07-01T10:00:00Z',endTime='2027-07-01T10:00:00Z',fineStepSec=1)
code,task,_=request('/visibility/tasks','POST',planning);assert code==200
taskBefore=request('/visibility/tasks/'+task['taskId'])[1];assert taskBefore['status'] in ('PENDING','RUNNING'),taskBefore
header='catalogKey,name,modelType,epochTime,semiMajorAxisKm,eccentricity,inclinationDeg,raanDeg,argPeriapsisDeg,meanAnomalyDeg,belong\n'
data=(header+''.join(f'C08-INT-{i},C08-interrupt-{i},KEPLER_6,2026-07-01T10:00:00Z,7278.137,0,50,30,0,30,US\n' for i in range(20000))).encode()
batch=upload('c08-interrupted.csv',data,'TARGET','CSV');assert batch['status'] in ('UPLOADED','PARSING','PARSED','VALIDATING'),batch
(EV/('recovery-before-'+batch['batchId']+'.json')).write_text(json.dumps(dict(taskBefore=taskBefore,batchBefore=batch,pid=pid),ensure_ascii=False,indent=2))
observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert '--server.port=18088' in observed['CommandLine'] and run.as_posix() in observed['CommandLine']
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
# 使用本轮新Temp无残留编译目录，原运行根/数据库/文件保持，原版服务不触及。
build=Path(json.loads((ROOT/'verification/runtime/C08/runtime.json').read_text())['build']);args=meta['argv'];args[args.index('-cp')+1]=str(build/'classes')+';'+(ROOT/'verification/runtime/C07/classpath.txt').read_text().strip()
p=subprocess.Popen(args,cwd=meta['cwd'],stdout=(run/'recovery-stdout.log').open('wb'),stderr=(run/'recovery-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta.update(pid=p.pid,argv=args);metaFile.write_text(json.dumps(meta,indent=2))
for i in range(60):
 try:
  if request('/health')[0]==200:break
 except Exception:pass
 time.sleep(1)
afterBatch=request('/catalog/imports/'+batch['batchId'])[1];afterTask=request('/visibility/tasks/'+task['taskId'])[1]
assert afterBatch['status']=='VALIDATION_FAILED' and any(x['code']=='INTERRUPTED' for x in afterBatch['issues']),afterBatch
assert afterTask['status']=='FAILED',afterTask
history=request('/visibility/task-results/'+original['id'])[1];assert history['status']=='SUCCEEDED' and history['catalogSnapshotJson']==original['catalogSnapshotJson'] and history['resultJson']==original['resultJson']
assert request('/catalog/changes?catalogKey=C08-TARGET&pageSize=200')[1]['total']>=8
result=dict(oldPid=pid,newPid=p.pid,actualInterruptedTaskBefore=taskBefore,actualInterruptedBatchBefore=batch,batchAfter=afterBatch,taskAfter=afterTask,persistedSuccessId=original['id'],persistedSnapshotAndResultUnchanged=True,seededNonterminalUsed=False)
(EV/'recovery-result.json').write_text(json.dumps(result,ensure_ascii=False,indent=2));print(json.dumps(result,ensure_ascii=False),flush=True)
