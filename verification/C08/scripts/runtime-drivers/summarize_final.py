from pathlib import Path
import json,datetime,xml.etree.ElementTree as ET,hashlib
root=Path.cwd();ev=root/'verification/C08';info=json.loads((root/'verification/runtime/C08/runtime.json').read_text());build=Path(info['build']);m=json.loads((ev/'numeric-final-java8-full-command.json').read_text());start=datetime.datetime.fromisoformat(m['startUtc']).timestamp();end=datetime.datetime.fromisoformat(m['endUtc']).timestamp();reports=[];skipped=[];counts=dict(tests=0,failures=0,errors=0,skipped=0)
for p in sorted((build/'surefire-reports').glob('TEST-*.xml')):
 if not start<=p.stat().st_mtime<=end:continue
 doc=ET.parse(p).getroot();row=dict(file=str(p),sha256=hashlib.sha256(p.read_bytes()).hexdigest())
 for k in counts:row[k]=int(doc.attrib.get(k,0));counts[k]+=row[k]
 reports.append(row)
 for case in doc.findall('testcase'):
  if case.find('skipped') is not None:skipped.append(dict(classname=case.get('classname'),name=case.get('name'),reason=case.find('skipped').get('message')))
counts['passed']=counts['tests']-counts['failures']-counts['errors']-counts['skipped']
recovery=json.loads((ev/'recovery-result.json').read_text());meta=json.loads((root/'verification/runtime/C08/backend-process.json').read_text());runtime=Path(meta['runRoot']);originals=[]
for batch in ['actualInterruptedBatchBefore']:
 b=recovery[batch];matches=[]
 for f in (runtime/'catalog').rglob('*'):
  if f.is_file() and hashlib.sha256(f.read_bytes()).hexdigest()==b['fileSha256']:matches.append(str(f))
 assert matches;originals.append(dict(batchId=b['batchId'],sha256=b['fileSha256'],matches=matches))
frozen=json.loads((ev/'最终冻结源码.json').read_text());fingerprint=hashlib.sha256(json.dumps(frozen,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
summary=dict(backendCounts=counts,skipped=skipped,surefireReportDirectory=str(build/'surefire-reports'),onlyCommandWindowReports=reports,sourceFingerprint=fingerprint,sourceFileCount=len(frozen),recoveredOriginalFileShaMatches=originals,isolatedPomSha256=hashlib.sha256(Path(info['pom']).read_bytes()).hexdigest())
(ev/'最终验证摘要.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps({k:summary[k] for k in ('backendCounts','sourceFingerprint','sourceFileCount')},ensure_ascii=False))
