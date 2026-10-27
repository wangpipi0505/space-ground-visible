"""以版本与validatedAt推进证明确实完成20k库内重新校验，保留先前no-op历史。"""
import os,sys,json,time
os.environ['C08_BASE_URL']='http://127.0.0.1:18089/api/v1/space'
from http_acceptance import *
sys.argv.append('--capacity');guard();cap=json.loads((ROOT/'verification/runtime/C08/capacity-process.json').read_text());data=(Path(cap['runRoot'])/'c08-20000.csv').read_bytes()
batch=wait(upload('c08-revalidation.csv',data,'TARGET','CSV'));before=batch;attempts=[];start=time.perf_counter()
for i in range(10):
    time.sleep(.1);code,current,_=request('/catalog/imports/'+batch['batchId']+'/validate','POST');assert code==202
    attempts.append({'version':current['version'],'status':current['status']})
    if current['version']>before['version']:break
else:raise AssertionError('未能开始真实新轮校验')
while True:
    time.sleep(.1);batch=request('/catalog/imports/'+batch['batchId'])[1]
    if batch['status'] in ('VALIDATED','VALIDATION_FAILED') and batch['version']>before['version']:break
    assert time.perf_counter()-start<180
elapsed=time.perf_counter()-start
assert batch['status']=='VALIDATED' and batch['errorRows']==0 and batch['validatedAt']!=before['validatedAt']
result=dict(before=before,after=batch,attempts=attempts,totalRevalidationSeconds=elapsed,boundary='调用前100ms等待、202投递、解析原文件、库内10万条目录比对、持久化校验结果和100ms轮询均计入；不是no-op',catalogTotal=request('/catalog/items/targets?pageSize=1')[1]['total'])
(EV/'capacity-actual-revalidation.json').write_text(json.dumps(result,ensure_ascii=False,indent=2));print('PASS actual revalidation',elapsed,'versions',before['version'],batch['version'])
