"""C08目标目录容量驱动：只允许18089隔离demo，20k真实上传/校验/提交，数据生成在Temp。"""
from pathlib import Path
import os,sys,json,time,hashlib,statistics,platform
os.environ['C08_BASE_URL']='http://127.0.0.1:18089/api/v1/space'
from http_acceptance import request,guard,upload,wait,commit,ROOT,EV
sys.argv.append('--capacity')
guard();meta=json.loads((ROOT/'verification/runtime/C08/capacity-process.json').read_text());run=Path(meta['runRoot'])
if '--sample' in sys.argv:
    out={}
    for label,path in [('catalog','/catalog/items/targets?pageNumber={}&pageSize=50&state=ACTIVE'),('auditHistory','/catalog/changes?pageNumber={}&pageSize=50&catalogType=TARGET'),('importHistory','/catalog/imports?pageNumber=1&pageSize=50')]:
        for i in range(10):assert request(path.format(i+1))[0]==200
        samples=[]
        for i in range(50):
            code,value,elapsed=request(path.format((i*37)%2000+1));assert code==200;samples.append(elapsed*1000)
        out[label]=dict(samplesMs=samples,p95Ms=sorted(samples)[int(.95*len(samples)+.999999)-1],meanMs=statistics.mean(samples),total=value['total'],warmup=10,sampleCount=50,algorithm='排序后的ceil(0.95*N)序位，1-based nearest rank',filter=path)
        if label in ('catalog','auditHistory'):assert value['total']==100000,value['total']
    (EV/'capacity-100k-samples.json').write_text(json.dumps(out,ensure_ascii=False,indent=2));print(json.dumps(out),flush=True);sys.exit(0)
header='catalogKey,name,modelType,epochTime,semiMajorAxisKm,eccentricity,inclinationDeg,raanDeg,argPeriapsisDeg,meanAnomalyDeg,belong,weightKg\n'
data=(header+''.join(f'C08-CAP-{i:06d},C08-cap-{i:06d},KEPLER_6,2026-07-01T10:00:00Z,7278.137,0,50,30,0,30,US,120\n' for i in range(20000))).encode()
file=run/'c08-20000.csv';file.write_bytes(data)
result=dict(machine=platform.platform(),cpu=platform.processor(),fileBytes=len(data),fileSha256=hashlib.sha256(data).hexdigest(),rows=20000,heap='-Xms256m -Xmx1536m',database='H2 1.4.200 file MySQL mode',runRoot=str(run),coldWarm='首次该文件导入；服务已启动健康并加载demo；未预热导入',generatedRule='C08-CAP-000000..019999唯一键/名称，固定合成KEPLER、US、120kg；无生产数据')
start=time.perf_counter();batch=wait(upload(file.name,data,'TARGET','CSV'));result['uploadParseValidateSeconds']=time.perf_counter()-start;result['validatedBatch']=batch
assert batch['status']=='VALIDATED' and batch['errorRows']==0 and batch['warnRows']==0,batch
start=time.perf_counter();code,new,_=request('/catalog/imports/'+batch['batchId']+'/validate','POST');assert code==202
batch=wait(new);result['revalidationSeconds']=time.perf_counter()-start
assert batch['status']=='VALIDATED' and batch['errorRows']==0,batch
start=time.perf_counter();code,committed,_=commit(batch);result['commitSeconds']=time.perf_counter()-start;result['committedBatch']=committed
assert code==200 and committed['status']=='COMMITTED',(code,committed)
code,page,_=request('/catalog/items/targets?keyword=C08-CAP-&pageSize=1');result['persistedCount']=page['total'];assert page['total']==20000
checks=[]
for i in (0,9999,19999):
    code,item,_=request('/catalog/items/targets/C08-CAP-'+f'{i:06d}');assert code==200 and item['name']==f'C08-cap-{i:06d}' and item['rowVersion']==1 and item['semiMajorAxis']=='7278137'
    checks.append(item)
result['samples']=checks
code,audits,_=request('/catalog/changes?batchId='+batch['batchId']+'&pageSize=1');assert audits['total']==20000;result['auditCount']=audits['total']
# 20001行必须在提交之前终止，无新增活动目标/审计；失败批次与原始文件仍可诊断。
over=data+b'C08-CAP-OVER,C08-cap-over,KEPLER_6,2026-07-01T10:00:00Z,7278.137,0,50,30,0,30,US,120\n'
overBatch=wait(upload('c08-20001.csv',over,'TARGET','CSV'));result['overLimitBatch']=overBatch
assert overBatch['status'] not in ['VALIDATED','COMMITTED'],overBatch
assert request('/catalog/items/targets?keyword=C08-CAP-&pageSize=1')[1]['total']==20000
(EV/'capacity-20k.json').write_text(json.dumps(result,ensure_ascii=False,indent=2));print(json.dumps({k:v for k,v in result.items() if k not in ['samples']},ensure_ascii=False),flush=True)
