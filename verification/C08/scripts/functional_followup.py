"""C08已成功任务后目录变化/软删及历史冻结、失败输入和新资源限额的真实HTTP复核。"""
import json,time
from http_acceptance import *
guard();planning=json.loads((EV/'planning-browser-result.json').read_text());detail=planning['detail'];snapshot=detail['catalogSnapshotJson']
def item():
    code,value,_=request('/catalog/items/targets/C08-TARGET');assert code==200;return value
target=item();reason='C08验证目录变更不会回写历史任务完整冻结快照'
code,edited,_=request('/catalog/items/targets/C08-TARGET','PUT',dict(patch={'comment':'C08快照后变更'},expectedRowVersion=target['rowVersion'],reason=reason,allowWarnings=False));assert code==200,(code,edited)
code,conflict,_=request('/catalog/items/targets/C08-TARGET','PUT',dict(patch={'comment':'stale'},expectedRowVersion=target['rowVersion'],reason=reason,allowWarnings=False));assert code==409 and 'C08-TARGET' in conflict['conflictKeys'] and conflict['requestId'],conflict
code,deleted,_=request('/catalog/items/targets/C08-TARGET','DELETE',dict(confirmText='确认删除',expectedRowVersion=edited['rowVersion'],reason=reason));assert code==200,(code,deleted)
assert request('/catalog/items/targets/C08-TARGET')[0]==404
history=request('/visibility/task-results/'+detail['id'])[1];assert history['catalogSnapshotJson']==snapshot and history['status']=='SUCCEEDED'
code,restored,_=request('/catalog/items/targets/C08-TARGET/restore','POST',dict(expectedRowVersion=deleted['rowVersion'],reason=reason));assert code==200,(code,restored)
assert request('/visibility/task-results/'+detail['id'])[1]['catalogSnapshotJson']==snapshot
# JSON空字符串不等于null，ERROR不可被allowWarnings绕过，且没有部分目录变更。
bad=json.dumps(dict(schemaVersion='1.0',catalogType='TARGET',items=[{'catalogKey':'C08-TARGET','name':''}])).encode()
batch=wait(upload('c08-empty-string.json',bad,'TARGET','JSON'));assert batch['errorRows']==1
code,error,_=commit(batch,True);assert code==422 and error['requestId'],(code,error)
assert item()['name']==restored['name']
# 单独的双行TLE更新保留既有名称；规范化毫秒WARN明确确认，不能替代ERROR校验。
tle=(ROOT/'test-data/reference/catalog/C08/c08-satellite-two.tle').read_bytes()
batch=wait(upload('c08-satellite-two.tle',tle,'SATELLITE','TLE'));assert batch['status']=='VALIDATED' and batch['errorRows']==0
code,blocked,_=commit(batch,False);assert code==422
code,tleResult,_=commit(batch,True);assert code==200,(code,tleResult)
assert request('/catalog/items/satellites/SAT-99981')[1]['name']=='C08合成TLE观测星'
# 异步解析限额是202接收后失败批次；GET200提供诊断，不冒称上传直接HTTP413。
cols=['catalogKey']+[f'future{i}' for i in range(64)]
wide=(','.join(cols)+'\n'+','.join(['C08-WIDE']+['x']*64)+'\n').encode()
batch=wait(upload('c08-wide.csv',wide));assert batch['status']=='VALIDATION_FAILED' and any(i['code']=='FIELD_LIMIT' for i in batch['issues']),batch
code,wideBlocked,_=commit(batch,True);assert code!=200
assert request('/catalog/items/stations/C08-WIDE')[0]==404
dot=wait(upload('c08-dot-after.csv',b'catalogKey\n..\n'));assert dot['errorRows']==1
(EV/'functional-followup.json').write_text(json.dumps(dict(historyId=detail['id'],snapshotSha256=hashlib.sha256(snapshot.encode()).hexdigest(),snapshotUnchangedAfterEditAndDelete=True,conflict=conflict,emptyStringError=error,twoLineTle=tleResult,wideBatch=batch,wideCommitStatus=code,reservedSegmentBatch=dot,restored=restored),ensure_ascii=False,indent=2));print('PASS snapshot immutable; 409/conflict key; edit/delete/restore; ERROR422; two-line TLE; async FIELD_LIMIT; reserved segment',flush=True)
