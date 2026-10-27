"""仅收口I01静态合同文案与证据；不重跑/改写产品包、全套报告或服务。"""
from pathlib import Path
import datetime,hashlib,json,shutil,subprocess,sys,xml.etree.ElementTree as ET
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest();meta=lambda p:dict(bytes=p.stat().st_size,sha256=sha(p));finger=lambda v:hashlib.sha256(json.dumps(v,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
current=sources();old=read(ev/'contract-fix-before-最终冻结源码.json');assert [p for p in current if old.get(p)!=current[p]]==['docs/openapi/openapi.json']
baseline=read(ev/'contract-fix-baseline.json');package=read(ev/'package-runtime-audit-final.json');assert sha(ev/'package-runtime-audit-final.json')==baseline['runtimeMetadataSha256'] and sha(Path(package['jarPath']))==package['jarSha256'];assert sha(ev/'最终全分支审查报告.md')==baseline['strongestReviewSha256']
if '--bind-evidence' in sys.argv:
    assert current==read(ev/'最终冻结源码.json');proof=read(ev/'contract-final-before-root-staging.json');assert proof['indexSha256']==baseline['indexSha256'] and proof['indexUnchangedBeforeRootStaging']
    white=read(ev/'源码白名单.json');assert len(white)==38 and all(sha(root/p)==v for p,v in white.items())
    oldEvidence=read(ev/'contract-fix-before-证据白名单.json')['files'];rootOwned={'verification/C08/证据核验.json','verification/C08/根代理运行产物核验.json','verification/C08/最终全分支审查报告.md'}
    allowed={f'verification/C08/{n}' for n in ['实现报告.md','最终冻结源码.json','源码白名单.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']};changed={p for p,v in oldEvidence.items() if p not in rootOwned and meta(root/p)!=v};assert changed==allowed,changed
    for name in ['实现报告.md','最终冻结源码.json','源码白名单.json','最终验证摘要.json','最终运行交接.json','运行驱动源码摘要.json']:assert meta(ev/('contract-fix-before-'+name))==oldEvidence['verification/C08/'+name]
    for name,key in [('证据核验.json','rootEvidenceSha256'),('根代理运行产物核验.json','rootRuntimeEvidenceSha256')]:assert sha(ev/('contract-fix-before-'+name))==baseline[key]
    drivers=read(ev/'contract-final-drivers.json');assert len(drivers)==59 and all(sha(root/p)==v for p,v in drivers.items())
    keys=(set(oldEvidence)-rootOwned)|{p.relative_to(root).as_posix() for p in ev.glob('contract-*') if p.is_file()}|{p.relative_to(root).as_posix() for p in (ev/'scripts/runtime-drivers').glob('contract_*.py')}|{'verification/C08/contract-fix-changed-files.json','verification/C08/contract-final-verification.json'}
    changes=dict(changedSourceFiles=['docs/openapi/openapi.json'],changedDescriptionPointers=read(ev/'contract-fix-check.json')['descriptions'],changedExistingImplementationEvidence=sorted(allowed|{'verification/C08/证据白名单.json'}),newEvidenceAndSnapshots=sorted(keys-set(oldEvidence)),sourceWhitelistCount=38,driverCount=59)
    (ev/'contract-fix-changed-files.json').write_text(json.dumps(changes,ensure_ascii=False,indent=2),encoding='utf-8')
    result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),sourceFingerprint=finger(current),sourceFileCount=395,sourceWhitelistCount=38,driverCount=59,evidenceFileCount=len(keys),changedSourceKeys=['docs/openapi/openapi.json'],javaAndFrontendModuleBytesUnchanged=True,allOriginalCommandJsonAndRawStreamsUnchanged=True,old104SurefireReportsUnchanged=read(ev/'contract-fix-check.json')['old104SurefireReportsUnchanged'],oldEvidenceChangedOnlyAuthorizedFiles=sorted(changed),runtimeMetadata='package-runtime-audit-final.json',runtimeMetadataAndJarUnchanged=True,backendPid=64696,gatewayPid=54384,contractCommand='contract-final-openapi-revalidate-test-command.json',contractSummary='contract-final-test-summary.json',rootCurrentEvidenceNotOverwritten=True,strongestReviewUnchanged=True,indexUntouchedBeforeRootStaging=True)
    (ev/'contract-final-verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');manifest=dict(createdUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='C08实现者证据含I01静态合同修正；根当前核验/最强原报告不纳入实现者哈希，其历史备份保真；不含白名单自身/Temp包/配置',files={p:meta(root/p) for p in sorted(keys)})
    (ev/'证据白名单.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2),encoding='utf-8');assert all(meta(root/p)==v for p,v in manifest['files'].items());subprocess.run(['git','diff','--check'],check=True);print('PASS final evidence',len(keys),'source whitelist38/395 frozen/59 drivers; source only OpenAPI; unchanged old104XML/JAR/static/root originals');sys.exit(0)
label='contract-final-openapi-revalidate-test';command=read(ev/(label+'-command.json'));assert command['exitCode']==0 and command['sourcesUnchanged'] and command['sources']==current and command['sourcesAfter']==current
info=read(root/'verification/runtime/C08/contract-runtime.json');directory=Path(info['build'])/'surefire-reports';files=list(directory.glob('TEST-*.xml'));assert len(files)==1 and files[0].name.endswith('CatalogOpenApiTest.xml');xml=ET.parse(files[0]).getroot();counts={k:int(xml.get(k,'0')) for k in ['tests','failures','errors','skipped']};assert counts==dict(tests=2,failures=0,errors=0,skipped=0)
start=datetime.datetime.fromisoformat(command['startUtc']).timestamp();end=datetime.datetime.fromisoformat(command['endUtc']).timestamp();assert start-2<=files[0].stat().st_mtime<=end+2
priorSummary=read(ev/'contract-fix-before-最终验证摘要.json');assert directory.resolve()!=Path(priorSummary['surefireReportDirectory']).resolve() and len(priorSummary['onlyCommandWindowReports'])==104 and all(sha(Path(p['file']))==p['sha256'] for p in priorSummary['onlyCommandWindowReports'])
ports=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command','Get-NetTCPConnection -LocalPort 18088,5188 -State Listen | Select-Object LocalAddress,LocalPort,OwningProcess | ConvertTo-Json'],encoding='utf-8'));owners={p['LocalPort']:p['OwningProcess'] for p in ports};assert owners=={18088:64696,5188:54384}
testSummary=dict(command=label+'-command.json',counts=counts,isolatedPomPath=info['pom'],isolatedPomSha256=sha(Path(info['pom'])),surefireWorkingDirectory=info['surefireWorkingDirectory'],surefireReportDirectory=str(directory),onlyCommandWindowReports=[dict(file=str(files[0]),sha256=sha(files[0]),**counts)],staticOpenApiSha256=current['docs/openapi/openapi.json'],fullBackendAndContractSourceMapMatches=True,old104SurefireReportsUnchanged=True,onlySourceChange='docs/openapi/openapi.json',sourceFingerprint=finger(current),unchangedRuntimeMetadata='package-runtime-audit-final.json',jarSha256=package['jarSha256'],ports=ports)
(ev/'contract-final-test-summary.json').write_text(json.dumps(testSummary,ensure_ascii=False,indent=2),encoding='utf-8')
white=read(ev/'contract-fix-before-源码白名单.json');white={p:current[p] for p in white};white['docs/openapi/openapi.json']=current['docs/openapi/openapi.json'];assert len(white)==38
(ev/'源码白名单.json').write_text(json.dumps(white,ensure_ascii=False,indent=2),encoding='utf-8');(ev/'最终冻结源码.json').write_text(json.dumps(current,ensure_ascii=False,indent=2),encoding='utf-8')
summary=dict(priorSummary,sourceFingerprint=finger(current),sourceWhitelistCount=38,openApiContractCommand=label+'-command.json',openApiContractSummary='contract-final-test-summary.json',javaFrontendAndRuntimeUnchangedForContractFix=True)
(ev/'最终验证摘要.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8');handoff=read(ev/'contract-fix-before-最终运行交接.json');packagedFingerprint=handoff['sourceFingerprint'];handoff.update(sourceFingerprint=finger(current),sourceWhitelistCount=38,packagedProductSourceFingerprint=packagedFingerprint,openApiContractCommand=label+'-command.json',openApiContractSummary='contract-final-test-summary.json',staticOpenApiBundledInJar=False,runtimeMetadataUnchanged='package-runtime-audit-final.json')
(ev/'最终运行交接.json').write_text(json.dumps(handoff,ensure_ascii=False,indent=2),encoding='utf-8')
report=ev/'实现报告.md';text=report.read_text(encoding='utf-8');text=text.replace(packagedFingerprint,finger(current),1).replace('`源码白名单.json`共37项','`源码白名单.json`共38项',1)
text=text.replace('## 1. 最终结果与范围\n','## 1. 最终结果与范围\n\nI01文案末轮仅重新执行既有静态OpenAPI合同2项；下列Java539/前端190/构建及运行包沿用已核对的未变模块字节和原始证据，未重跑无关套件或服务。\n',1)
text=text.replace('## 7. 独立打包与本地交接\n','## 7. 独立打包与本地交接\n\nI01仅修改仓库静态OpenAPI文案，以下JAR未打入该文档，本轮未重新打包、重启或更换静态资源；包/端口/PID与审计末轮一致。\n',1)
start=text.index('| 文件 | SHA256 |',text.index('## 8. '));stop=text.index('\n\nMySQL/',start);text=text[:start]+'| 文件 | SHA256 |\n| --- | --- |\n'+'\n'.join('| `'+p+'` | `'+v+'` |' for p,v in white.items())+text[stop:]
check=read(ev/'contract-fix-check.json');text+='''

## 12. 最强全分支审查I01：静态HTTP413与异步批次失败文案修正

仅修改docs/openapi/openapi.json的18个description字符串：15处目录413、上传/重校验两处202、批次查询200。逐行18+/18-，换行数/BOM及原排版不变；遮蔽这18处后全JSON结构完全相同，因此schema、状态码集合、参数、路径和51操作均未改变。Java/前端源完全不变，无新业务单测或产品行为改动。最强原报告未覆盖，开工前395冻结/37白名单/报告/摘要/交接/718证据清单及根两核验均保留contract-fix-before-*原字节。

具体413路由边界如下（均位于/api/v1/space/catalog；413状态码保留）：

| 路由 | 413边界/异步区别 |
| --- | --- |
| POST /imports | 原始流实际超过20MiB或容器multipart超限同步413；ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT解析失败不归入上传直接413 |
| GET /imports | 批次历史同步JSON出站数值资源边界，不收文件 |
| GET /imports/template | 保留统一413声明；模板生成无文件上传/解析大小或行数的直接413条件，不假称走JSON数值输出守卫 |
| GET /imports/{batchId} | 同步JSON出站数值边界；失败批次仍200、status=VALIDATION_FAILED及issues |
| GET /imports/{batchId}/rows | 历史raw/normalized/before/after出站NUMBER_LIMIT；不把异步解析失败当该查询直接413 |
| GET /imports/{batchId}/errors.csv | 保留统一413声明；错误报告下载不重新解析原文件，无上传大小/解析行数直接413条件 |
| POST /imports/{batchId}/validate | 已排队/运行可返回原状态而不重复调度；异步解析失败归批次，出站JSON数值边界另行说明 |
| POST /imports/{batchId}/commit | 同步请求JSON数值NUMBER_LIMIT，不上传或重解析文件 |
| POST /imports/{batchId}/rollback | 同步请求JSON数值NUMBER_LIMIT，不上传或重解析文件 |
| GET /items/{catalogType} | 目录对象/历史载荷出站JSON数值NUMBER_LIMIT |
| GET /items/{catalogType}/{catalogKey} | 详情/历史载荷出站JSON数值NUMBER_LIMIT |
| PUT /items/{catalogType}/{catalogKey} | 补丁入站或对象响应出站数值NUMBER_LIMIT |
| DELETE /items/{catalogType}/{catalogKey} | 请求JSON/返回对象历史数值NUMBER_LIMIT |
| POST /items/{catalogType}/{catalogKey}/restore | 请求JSON/返回对象历史数值NUMBER_LIMIT |
| GET /changes | 历史before/after出站JSON数值NUMBER_LIMIT |

上传202只说明可靠保存/调度，不保证资源解析通过；批次200只说明查询成功，不是VALIDATED。重校验202另明确“请求已受理；已排队或运行时返回原状态，不重复调度”，与CatalogImportService.scheduled.contains真实no-op分支及C08旧容量事实一致；需要重校验时才异步执行。ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等问题均按异步批次VALIDATION_FAILED和issues供调用方查询。

contract-fix-apply-check/contract-fix-revalidate-check及末轮轻量检查核对全部15条路由、Controller实际MultipartFile/body/exact使用、CatalogJson入站token/出站Decimal守卫及revalidate no-op代码。只读对照既有CatalogHttpTest实际断言：上传helper为202、ready查询为200、极端数值批次失败/NUMBER_LIMIT、同步补丁413/NUMBER_LIMIT与20MiB+1流413；同时核对audit-final539历史XML中极端数值HTTP用例确实通过。不把该只读对照说成本轮新跑HTTP。

文案第一版既有CatalogOpenApiTest2项通过后，针对重校验no-op只调同一description，保存第一版文档/检查驱动/2项XML及原命令双流，再以contract-final-openapi-revalidate-test在最终文案上重跑同一2项，作为最终合同权威。独立合同POM/build不覆盖audit-final539的104份XML，全部旧报告SHA仍逐项相同；旧539、190/构建、打包、浏览器、容量均未重跑。
'''
text+=f"\n最终合同命令 `{label}-command.json`，2测试/0失败/0错误/0skip、1份本轮CatalogOpenApiTest XML；POM `{info['pom']}`，cwd `{info['surefireWorkingDirectory']}`，独立报告目录 `{directory}`；逐项SHA与实际UTC窗口见contract-final-test-summary.json。\n"
text+='''
整体395源仅OpenAPI文案SHA改变，白名单新增该文件为38项；backend/前端模块指纹与原539/190完全一致。最终运行包仍为package-runtime-audit-final.json/JAR193caefca64792e396a289fd0c5b0380cc162f848dfcf2f23612d647a1caa35a，后端18088/PID64696、网关5188/PID54384和8静态文件manifest均不变；JAR不包含仓库静态OpenAPI，不把旧包冒称重新消费了本轮文案。当前整体指纹与包当时整体指纹在最终运行交接分别列示，合同证据单列，不迁就指纹重跑无关模块。验收驱动原56项加3个本项专用小驱动为59项，见contract-final-drivers.json；当前根两核验/最强原报告不由实现者刷新。增量/绑定见contract-fix-changed-files.json、contract-final-verification.json。未git add/提交/标签/重启或推进D，完成后停止全部写文件，交最强模型增量复审。
'''
report.write_text(text,encoding='utf-8',newline='\n')
drivers=read(ev/'运行驱动源码摘要.json')
for p in sorted((root/'verification/runtime/C08').glob('contract_*.py')):shutil.copy2(p,ev/'scripts/runtime-drivers'/p.name);drivers[p.name]=sha(p)
(ev/'运行驱动源码摘要.json').write_text(json.dumps(drivers,ensure_ascii=False,indent=2),encoding='utf-8');allDrivers={p.relative_to(root).as_posix():sha(p) for p in sorted((ev/'scripts').rglob('*')) if p.is_file()};assert len(allDrivers)==59
(ev/'contract-final-drivers.json').write_text(json.dumps(allDrivers,ensure_ascii=False,indent=2),encoding='utf-8')
assert sha(Path(baseline['indexPath']))==baseline['indexSha256'];(ev/'contract-final-before-root-staging.json').write_text(json.dumps(dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),indexSha256=baseline['indexSha256'],indexUnchangedBeforeRootStaging=True,rootEvidenceOriginalsBackedUp=True),ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True);print('PASS final 2 OpenAPI contract tests/1 new XML;38-source whitelist/395 freeze/59 drivers;unchanged Java/frontend/JAR/static/old104XML;report and isolated contract evidence updated')
