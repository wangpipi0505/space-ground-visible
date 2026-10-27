"""仅对本轮127.0.0.1显式可写demo运行；真实multipart/轮询/提交，禁止生产地址。"""
from pathlib import Path
import json, urllib.request, urllib.error, time, uuid, hashlib, sys, os

ROOT=Path(__file__).resolve().parents[3]; EV=ROOT/'verification/C08'; BASE='http://127.0.0.1:18088/api/v1/space'
BASE=os.environ.get('C08_BASE_URL',BASE)
assert BASE in ('http://127.0.0.1:18088/api/v1/space','http://127.0.0.1:18089/api/v1/space'), '仅允许C08隔离loopback端口'
RUN=Path(json.loads((ROOT/'verification/runtime/C08/runtime.json').read_text())['runRoot'])
COUNT=0; SESSION=time.strftime('%Y%m%dT%H%M%S',time.gmtime())
def request(path, method='GET', data=None, headers=None, raw=False):
    global COUNT
    COUNT+=1; headers=headers or {}
    if isinstance(data,dict):data=json.dumps(data,ensure_ascii=False).encode();headers['Content-Type']='application/json'
    start=time.perf_counter()
    try:r=urllib.request.urlopen(urllib.request.Request(BASE+path,data=data,headers=headers,method=method),timeout=180)
    except urllib.error.HTTPError as e:r=e
    body=r.read(); elapsed=time.perf_counter()-start
    # 小型功能响应保留原字节；容量/采样响应仅保存指标，避免提交巨大运行数据。
    if '--capacity' not in sys.argv:
        (EV/f'http-{SESSION}-{COUNT:03d}-response.bin').write_bytes(body)
    value=body if raw else json.loads(body) if body else None
    return r.code,value,elapsed

def guard():
    c=request('/catalog/capabilities')[1]
    assert c['identityMode']=='DEMO_ANONYMOUS' and c['writeAllowed'],c

def upload(name,data,kind='STATION',fmt='CSV'):
    boundary='C08'+uuid.uuid4().hex; chunks=[]
    for key,value in dict(catalogType=kind,format=fmt,mode='UPSERT',sourceNote='C08隔离合成验收数据').items():
        chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: application/octet-stream\r\n\r\n'.encode()+data+f'\r\n--{boundary}--\r\n'.encode())
    code,batch,_=request('/catalog/imports','POST',b''.join(chunks),{'Content-Type':'multipart/form-data; boundary='+boundary}); assert code==202,(code,batch)
    return batch

def wait(batch):
    start=time.perf_counter()
    while batch['status'] in ['UPLOADED','PARSING','PARSED','VALIDATING']:
        assert time.perf_counter()-start<180,batch
        time.sleep(.1);code,batch,_=request('/catalog/imports/'+batch['batchId']);assert code==200
    return batch

def commit(batch,warnings=False):
    return request('/catalog/imports/'+batch['batchId']+'/commit','POST',dict(confirmText='确认导入',reason='C08隔离非生产测试核对目录后提交',allowWarnings=warnings,expectedVersion=batch['version'],baseCatalogVersion=batch['baseCatalogVersion']))

if __name__=='__main__':
    guard()
    # 仅一行保留段探针；在全新Temp库确认存取往返，不接触既有目录。
    data=b'catalogKey,name,longitudeDeg,latitudeDeg,heightM,minElevationDeg,maxElevationDeg\n.,C08-dot,0,0,0,0,90\n'
    batch=wait(upload('c08-dot.csv',data));print('DOT',json.dumps(batch,ensure_ascii=False),flush=True)
    if batch['errorRows']==0:
        code,result,_=commit(batch);assert code==200,(code,result)
        print('DOT_COMMITTED',request('/catalog/items/stations?keyword=C08-dot')[1],flush=True)
    # 有限未知列增长探针，每次仅10行，最大512列（约7千issue），不盲目放大。
    probes=[]
    for cols in (16,128,512):
        header=['catalogKey','name','longitudeDeg','latitudeDeg','heightM','minElevationDeg','maxElevationDeg']+[f'x{i}' for i in range(cols)]
        rows=[','.join(header)]+[','.join([f'C08-PROBE-{cols}-{i}',f'C08-probe-{i}','0','0','0','0','90']+['x']*cols) for i in range(10)]
        data=('\n'.join(rows)+'\n').encode();start=time.perf_counter();batch=wait(upload('c08-probe.csv',data));code,preview,_=request('/catalog/imports/'+batch['batchId']+'/rows?pageSize=20')
        probes.append(dict(columns=cols,rows=10,bytes=len(data),status=batch['status'],issueCount=sum(len(x['errors']) for x in preview['records']),seconds=time.perf_counter()-start,batchId=batch['batchId']))
    (EV/'probe-growth.json').write_text(json.dumps(probes,ensure_ascii=False,indent=2));print(json.dumps(probes),flush=True)
