"""只对本任务18091 UTC隔离MySQL demo执行合成目录/任务验收，绝不读取连接密码。"""
import hashlib,json,time,urllib.request,urllib.error,uuid
from pathlib import Path
ROOT=Path(__file__).resolve().parents[3];EV=ROOT/'verification/C09'
meta=json.loads((ROOT/'verification/runtime/mysql-local/runtime-utc.json').read_text(encoding='utf-8'))
assert meta['port']==18091 and meta['database']=='space_catalog_demo_20261027_02' and meta['healthy']
BASE='http://127.0.0.1:18091/api/v1/space';http=urllib.request.build_opener(urllib.request.ProxyHandler({}))
session=uuid.uuid4().hex[:8];counter=0;trace=[]
reason='C09独立MySQL合成数据验收核对目录变化'
def request(path,method='GET',body=None,headers=None):
 global counter
 headers=dict(headers or {})
 if isinstance(body,dict):body=json.dumps(body,ensure_ascii=False).encode();headers['Content-Type']='application/json'
 try:response=http.open(urllib.request.Request(BASE+path,data=body,headers=headers,method=method),timeout=90)
 except urllib.error.HTTPError as error:response=error
 data=response.read();counter+=1;name=f'mysql-http-{session}-{counter:03d}-response.bin';(EV/name).write_bytes(data)
 trace.append(dict(method=method,path=path,status=response.code,response=name,sha256=hashlib.sha256(data).hexdigest()))
 value=json.loads(data) if data else None
 return response.code,value
def ok(path,method='GET',body=None,headers=None,status=200):
 code,value=request(path,method,body,headers);assert code==status,(method,path,code,value);return value
def upload(file,kind,fmt):
 boundary='C09'+uuid.uuid4().hex;chunks=[]
 for key,value in dict(catalogType=kind,format=fmt,mode='UPSERT',sourceNote=reason).items():
  chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
 chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{file.name}"\r\nContent-Type: application/octet-stream\r\n\r\n'.encode()+file.read_bytes()+f'\r\n--{boundary}--\r\n'.encode())
 batch=ok('/catalog/imports','POST',b''.join(chunks),{'Content-Type':'multipart/form-data; boundary='+boundary,'Idempotency-Key':str(uuid.uuid4())},202)
 deadline=time.monotonic()+90
 while batch['status'] in ('UPLOADED','PARSING','PARSED','VALIDATING'):
  assert time.monotonic()<deadline,batch;time.sleep(.1);batch=ok('/catalog/imports/'+batch['batchId'])
 assert batch['status']=='VALIDATED' and batch['errorRows']==0,batch
 preview=ok('/catalog/imports/'+batch['batchId']+'/rows?pageSize=20');assert preview['total']>=1
 body=dict(confirmText='确认导入',reason=reason,allowWarnings=True,expectedVersion=batch['version'],baseCatalogVersion=batch['baseCatalogVersion'])
 key={'Idempotency-Key':str(uuid.uuid4())};committed=ok('/catalog/imports/'+batch['batchId']+'/commit','POST',body,key)
 assert committed['status']=='COMMITTED',committed
 replay=ok('/catalog/imports/'+batch['batchId']+'/commit','POST',body,key);assert replay==committed,'提交幂等重放不一致'
 return committed

caps=ok('/catalog/capabilities');assert caps['identityMode']=='DEMO_ANONYMOUS' and caps['writeAllowed']
fixtures=ROOT/'test-data/reference/catalog/C08';imports=[]
existing=ok('/catalog/imports?pageSize=200')['records']
for name,kind,fmt in [('c08-satellite.csv','SATELLITE','CSV'),('c08-target.json','TARGET','JSON'),('c08-station.xlsx','STATION','EXCEL'),('c08-satellite-three.tle','SATELLITE','TLE')]:
 digest=hashlib.sha256((fixtures/name).read_bytes()).hexdigest()
 # 仅恢复本任务同来源、同原字节且已提交的批次；首轮驱动format参数错误不重复导入已成功部分。
 previous=next((b for b in existing if b['sourceNote']==reason and b['fileSha256']==digest and b['catalogType']==kind and b['status']=='COMMITTED'),None)
 imports.append(dict(file=name,fileSha256=digest,batch=previous or upload(fixtures/name,kind,fmt),resumedEarlierCommittedBatch=bool(previous)))
 print('COMMITTED',name,flush=True)
satellite=ok('/catalog/items/satellites/C08-SAT');target=ok('/catalog/items/targets/C08-TARGET')
assert satellite['semiMajorAxis']=='7078137' and target['semiMajorAxis']=='7278137'
assert satellite['epochTime']==target['epochTime']=='2026-07-01T10:00:00Z',(satellite['epochTime'],target['epochTime'])
assert satellite['createTime'].endswith('Z') and target['createTime'].endswith('Z')
edited=ok('/catalog/items/targets/C08-TARGET','PUT',dict(patch={'comment':'C09 MySQL编辑'},expectedRowVersion=target['rowVersion'],reason=reason,allowWarnings=False))
assert int(edited['rowVersion'])==int(target['rowVersion'])+1
code,conflict=request('/catalog/items/targets/C08-TARGET','PUT',dict(patch={'comment':'stale'},expectedRowVersion=target['rowVersion'],reason=reason,allowWarnings=False));assert code==409 and 'C08-TARGET' in conflict['conflictKeys']
deleted=ok('/catalog/items/targets/C08-TARGET','DELETE',dict(confirmText='确认删除',expectedRowVersion=edited['rowVersion'],reason=reason));assert request('/catalog/items/targets/C08-TARGET')[0]==404
restored=ok('/catalog/items/targets/C08-TARGET/restore','POST',dict(expectedRowVersion=deleted['rowVersion'],reason=reason));assert not restored['deleted']
station_batch=imports[2]['batch'];inverse=None
for batch in (station_batch,None):
 current=ok('/catalog/items/stations?pageSize=1')['catalogVersion'];selected=batch or inverse
 selected=ok('/catalog/imports/'+selected['batchId'])
 inverse=ok('/catalog/imports/'+selected['batchId']+'/rollback','POST',dict(confirmText='确认回滚',reason=reason,expectedVersion=selected['version'],expectedCatalogVersion=current));assert inverse['rollbackOf']==selected['batchId']
assert not ok('/catalog/items/stations/C08-STATION')['deleted']
downlink=ok('/downlink/plan','POST',dict(startTime='2026-07-01T10:00:00Z',endTime='2026-07-02T10:00:00Z',satelliteIds=[1],coarseStepSec=60,fineStepSec=1,preGuardSec=0,postGuardSec=0,allowedGapSec=0,satelliteIllumination='ANY',stations=[dict(stationId='DEMO-STATION',minElevationDeg=0,maxElevationDeg=90)],links=[dict(satelliteId=1,stationId='DEMO-STATION')]))
windows=downlink['satelliteStationWindows'][0]['windows'];assert windows,'真实下传未产生窗口'
window=windows[0]
task=ok('/visibility/tasks','POST',dict(startTime=window['startTime'],endTime=window['endTime'],observerSatelliteIds=[1],targetIds=[2],maxApproximationDays=14,coarseStepSec=60,fineStepSec=.001,illuminationConstraint=dict(mode='ANY',observerStates=[],targetStates=[]),observationConstraints=[]))
deadline=time.monotonic()+90
while True:
 state=ok('/visibility/tasks/'+task['taskId'])
 if state['status'] not in ('PENDING','RUNNING'):break
 assert time.monotonic()<deadline;time.sleep(.1)
assert state['status']=='SUCCEEDED',state
history=ok('/visibility/task-results?keyword='+task['taskId']+'&pageSize=10');assert history['total']==1,history
detail=ok('/visibility/task-results/'+str(history['records'][0]['id']));assert detail['catalogSnapshotAvailable'] and detail['resultJson'] and detail['status']=='SUCCEEDED'
snapshot=detail['catalogSnapshotJson'];frozen=json.loads(snapshot);assert frozen['satellites'][0]['catalogKey']=='SAT-LEGACY-1'
before=ok('/catalog/items/targets/TGT-LEGACY-2');ok('/catalog/items/targets/TGT-LEGACY-2','PUT',dict(patch={'comment':'C09在任务后修改目录'},expectedRowVersion=before['rowVersion'],reason=reason,allowWarnings=False))
assert ok('/visibility/task-results/'+str(detail['id']))['catalogSnapshotJson']==snapshot
audit=ok('/catalog/changes?pageSize=200');assert audit['total']>=10
result=dict(session=session,database=meta['database'],port=18091,imports=imports,exactMeterValues=True,epochUtcRoundtrip=True,editDeleteRestore=True,staleConflict409=True,doubleInverseRollback=True,commitIdempotencyReplay=True,
 downlinkWindowCount=len(windows),task=state,historyId=detail['id'],snapshotSha256=hashlib.sha256(snapshot.encode()).hexdigest(),snapshotUnchangedAfterCatalogEdit=True,auditTotal=audit['total'],trace=trace)
(EV/('mysql-http-'+session+'-summary.json')).write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
print(json.dumps({k:result[k] for k in ('session','database','downlinkWindowCount','historyId','auditTotal','snapshotUnchangedAfterCatalogEdit')},ensure_ascii=False,indent=2),flush=True)
