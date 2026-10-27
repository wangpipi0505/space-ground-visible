"""C08四项最终审查修复的实际验证/报告收口；所有产品命令已结束后使用。"""
from pathlib import Path
import datetime,hashlib,json,re,shutil,subprocess,sys,urllib.request,xml.etree.ElementTree as ET
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest();finger=lambda v:hashlib.sha256(json.dumps(v,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
current=sources();assert current==read(ev/'最终冻结源码.json');frozen=read(ev/'final-review-frozen.json');assert finger(current)==frozen['sourceFingerprint']
labels=['final-review-java8-full-corrected','final-review-frontend-full-cleanup','final-review-frontend-build','final-review-isolated-package']
commands={label:read(ev/(label+'-command.json')) for label in labels}
for label,m in commands.items():
    prefix='frontend/' if 'frontend' in label else 'backend/'
    relevant=lambda data:{k:v for k,v in data.items() if k.startswith(prefix)}
    assert m['exitCode']==0 and m['sourcesUnchanged'] and relevant(m['sources'])==relevant(current) and relevant(m['sourcesAfter'])==relevant(current),label
package=read(ev/'package-runtime-final-review.json');assert sha(Path(package['jarPath']))==package['jarSha256'];front=Path(package['frontendRoot']);assert {p.relative_to(front).as_posix():sha(p) for p in front.rglob('*') if p.is_file()}==package['frontendManifest']
assert urllib.request.urlopen('http://127.0.0.1:5188/').read()==(front/'index.html').read_bytes()
original=read(ev/'planning-browser-result.json')['detail'];detail=json.load(urllib.request.urlopen('http://127.0.0.1:5188/api/v1/space/visibility/task-results/'+original['id']));assert detail['catalogSnapshotJson']==original['catalogSnapshotJson'] and detail['resultJson']==original['resultJson']
browserText=(ev/'final-review-browser-static-complete-stdout.bin').read_text(encoding='utf-8');browser=json.loads(browserText.split('### Result\n',1)[1].split('\n###',1)[0]);assert browser['commitStatus']=='COMMITTED' and browser['reloadNotifiedOnce'] and browser['wizardDomRetained']
assert read(ev/'final-review-browser-static-complete-command.json')['sourcesAfter']==current
(ev/'final-review-browser-result.json').write_text(json.dumps(browser,ensure_ascii=False,indent=2),encoding='utf-8')
info=read(root/'verification/runtime/C08/final-review-runtime.json');reportDir=Path(info['build'])/'surefire-reports';m=commands[labels[0]];start=datetime.datetime.fromisoformat(m['startUtc']).timestamp();end=datetime.datetime.fromisoformat(m['endUtc']).timestamp()
reports=[];skipped=[];counts=dict(tests=0,failures=0,errors=0,skipped=0)
for p in sorted(reportDir.glob('TEST-*.xml')):
    assert start-2<=p.stat().st_mtime<=end+2,p
    xml=ET.parse(p).getroot();row=dict(file=str(p),sha256=sha(p),**{k:int(xml.get(k,'0')) for k in counts});reports.append(row)
    for k in counts:counts[k]+=row[k]
    for case in xml.findall('testcase'):
        skip=case.find('skipped')
        if skip is not None:skipped.append(dict(classname=case.get('classname'),name=case.get('name'),reason=skip.get('message') or skip.text))
assert counts==dict(tests=539,failures=0,errors=0,skipped=2) and len(reports)==104;counts['passed']=counts['tests']-counts['skipped']
frontend=(ev/'final-review-frontend-full-cleanup-stdout.bin').read_text(encoding='utf-8');assert re.search(r'Tests\s+190 passed',frontend) and re.search(r'Test Files\s+35 passed',frontend)
baseline=read(ev/'final-review-fix-baseline.json');assert sha(Path(baseline['indexPath']))==baseline['indexSha256'] and sha(ev/'证据核验.json')==baseline['rootEvidenceSha256']
for name,data in baseline['fixtures'].items():p=root/'test-data/reference/catalog/C08'/name;assert p.stat().st_size==data['bytes'] and sha(p)==data['sha256']
summary=dict(backendCounts=counts,skipped=skipped,surefireReportDirectory=str(reportDir),onlyCommandWindowReports=reports,frontendCounts=dict(files=35,tests=190,passed=190,failures=0,executionParameter='--maxWorkers=1'),sourceFingerprint=frozen['sourceFingerprint'],sourceFileCount=len(current),sourceWhitelistCount=37,isolatedPomSha256=package['isolatedPomSha256'],authoritativeCommands=[label+'-command.json' for label in labels],browserFocusedResult=browser,priorCapacityAndFourFormatEvidenceRetainedWithoutRerun=True,capacityMeasuredAgainstPreviousNumericSource=True,indexUnchanged=True,allSevenFixtureDirectoryFilesUnchanged=True,persistedSnapshotResultUnchanged=True)
(ev/'最终验证摘要.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
handoff=dict(package,sourceWhitelistCount=37,moduleEvidence={label:{**{k:m[k] for k in ['exitCode','startUtc','endUtc','elapsedSeconds','sourcesUnchanged']},'relevantModuleShaMatchesFinal':True} for label,m in commands.items()},authoritativeCommands=summary['authoritativeCommands'],focusedBrowserEvidence='final-review-browser-static-complete-command.json',persistedSnapshotResultUnchanged=True,priorCapacityEvidence='numeric-final-capacity-sample-command.json',capacityNotRerunForTheseChanges=True)
(ev/'最终运行交接.json').write_text(json.dumps(handoff,ensure_ascii=False,indent=2),encoding='utf-8')
report=ev/'实现报告.md';text=report.read_text(encoding='utf-8');text=text.replace('534项：532实际通过','539项：537实际通过',1).replace('35文件184项全部通过','35文件190项全部通过（实际参数--maxWorkers=1）',1).replace('`pnpm build` 退出0','同版本vue-tsc与Vite构建退出0',1)
text=text.replace('最终后端冻结字节、同一100k业务数据、原V1—V14 schema','数值修复后/本轮全分支修复前冻结字节、同一100k业务数据、原V1—V14 schema',1)
six='''## 6. 冻结、原始命令与模块绑定

最终源映射395文件，整体指纹 `SOURCE`；后端指纹 `BACK`，前端指纹 `FRONT`。`最终冻结源码.json`给逐文件SHA，`源码白名单.json`共37项；全分支修复前的395源映射、30项白名单及交接/报告均按final-review-fix-before-*保留原字节，其他历史前缀继续保留。七个夹具目录文件均未改，来源/BOM声明仍匹配。

每条命令保留实际argv/cwd/UTC/退出码、执行前后395源SHA及分离原始双流。以下四条为本轮最终权威命令，均exit0且前后相关模块映射等于最终冻结（后端539完成后仅App测试清理改变前端）：

| 命令标签 | 时长 | UTC时间窗 |
| --- | --- | --- |
'''.replace('SOURCE',frozen['sourceFingerprint']).replace('BACK',frozen['backendFingerprint']).replace('FRONT',frozen['frontendFingerprint'])
for label,m in commands.items():six+=f"| `{label}` | {m['elapsedSeconds']:.3f}s | `{m['startUtc']}` → `{m['endUtc']}` |\n"
six+='''
后端Java8下mvn -f <全新Temp>/pom.xml test；前端实际node node_modules/vitest/vitest.mjs run --maxWorkers=1运行全部35文件190项，原20秒超时未改；构建实际node调用已安装pnpm入口执行同锁定vue-tsc -b及Vite build；同源mvn package -DskipTests。隔离POM不改变产品POM/依赖/插件版本，资源排除本地配置与历史static，Surefire cwd为真实backend。首次新Temp POM漏设cwd导致539项20失败88错误2skip，属于环境配置失败，保留原双流与Temp初始POM/报告XML；可复跑setup驱动已补同一设置。默认并行和首次串行全套均189通过/T25 20秒超时1失败，单例原样通过。App测试文件13次挂载多数未卸载，采用VTU标准enableAutoUnmount(afterEach)修正测试生命周期；App整文件从78.134s/1超时降为18.61s/13项全通过，断言/20秒阈值/产品不变，再以--maxWorkers=1完成全套190项。原默认并行和首次串行不写通过。另有pnpm路径不存在导致CreateProcess未启动（无子进程退出码、两个空流另名前缀保存），及保护驱动发现历史25384已被外部38776取代而在停止任何服务前退出；均保存原记录。浏览器首轮已通过编辑/丢响应，因重复文件DUPLICATE_FILE警告未认可而提交按钮正确禁用；明确核对该已知警告后重跑全聚焦链通过，失败原截图另前缀保留。历史测试、驱动失败、产品RED和容量命令均保留，不被本轮覆盖。

本轮只修四个已验证问题，产品/测试改变9文件（四问题8文件+既有App测试生命周期1文件）见第10节。容量与四格式全链未重跑，原实测是相应历史源的实际结果；本轮不改分页/CSV容量链路，不把历史容量冒称当前新后端全模块指纹完全相同。

'''
text=text[:text.index('## 6. ')] + six + text[text.index('## 7. '):]
seven=f'''## 7. 独立打包与本地交接

本轮全新Temp build同源独立JAR SHA **`{package['jarSha256']}`**，{package['productClassCount']}个产品class全部major52；V14存在，V15/已删索引测试/测试类/历史static/本地配置均未入包。未用mvn clean，未覆盖锁定主target JAR，旧交付包仍保留。

- 页面 http://127.0.0.1:5188 ，同源网关PID **{package['gateway']['pid']}**；静态根 `{package['frontendRoot']}`，HTTP index与完整manifest匹配新dist。
- 后端loopback18088 PID **{package['backend']['pid']}**，实际java -jar `{package['jarPath']}`；新交付根 `{package['deliveryRoot']}`，Orekit外置，运行数据根仍为原C08隔离小型demo Temp `{package['dataRoot']}`。
- 最终运行产物权威元数据为 `package-runtime-final-review.json` 与 `最终运行交接.json`；numeric/初轮/前端首修包及交接均保留历史原件。只核对并替换自有18088/5188进程，外部服务按启动前实际拥有者保护：18080/PID38776、18086/PID31456前后不变；旧25384已不在，C07的18087/5187当前均未监听（非本任务停止）。前后端口及实际命令快照分别在产物元数据/外部服务快照。

新静态包已真实验证：服务写入成功后延迟编辑响应→背景刷新入口同步守卫→详情DOM保留→旧工作台引用刷新一次；删除实际成功后浏览器响应abort→详情重读真实新版本/删除态→引用刷新一次→同版本再次重读不重复；恢复目标后再真实向导提交，服务已COMMITTED但响应延迟时刷新入口不会卸载向导，放行后只刷新一次并可关闭。模态遮罩阻止背景指针，本专项明确用真实DOM button.click触发相同刷新处理入口，不冒称背景按钮在模态内可直接指针点击。三张截图及最终CLI原始结果在final-review-browser-static-complete证据。历史成功任务完整快照/resultJson原字节仍匹配。没有重跑四格式或容量全链。

标准库网关仅loopback验收代理，不声称生产Nginx实机。MySQL/达梦/身份及既有生产边界保持。

'''
text=text[:text.index('## 7. ')] + seven + text[text.index('## 8. '):]
white=read(ev/'源码白名单.json');start=text.index('| 文件 | SHA256 |',text.index('## 8. '));end=text.index('\n\nMySQL/',start)
text=text[:start]+'| 文件 | SHA256 |\n| --- | --- |\n'+'\n'.join('| `'+p+'` | `'+v+'` |' for p,v in white.items())+text[end:]
text=text.split('\n## 10. ',1)[0]
text+='''

## 10. 全分支最终审查四项修复

候选657ae0182ced342cafd0cec0df1db04b94814478的原分域审查仍保留原结论，本节记录串行修复及新证据，等待根代理复审；未提交、未git add/动索引/标签或推进D阶段。

1. F01：真实CatalogManagement/ElementPlus/详情/向导组件延迟编辑、删除、提交三例先RED（能力API被再次调用而本应保持1次），最小在initialize检查原非响应式itemSaving与新增非响应式importBusy；向导busy同步事件通知父级，保留C07关闭回调和UID策略。三个GREEN均断言原UID、changed一次、完成后关闭/重新刷新可用，未把保存锁改响应式或调整ElementPlus动态关闭属性。
2. F02：编辑/删除/恢复真实组件写入reject后重读三例先RED（没有changed）；reload比较上次已观察rowVersion精确字符串及deleted状态后再通知，先发布latest使相同版本重复读不无限通知；reload期间同样通知busy保持挂载。GREEN断言新版本/页面值、第一次通知、重复不通知及同版本删除状态变化通知；实际静态浏览器另外做真实服务删除成功后route.abort、重读恢复父级引用核对。
3. XLSX：合法单列表头+第65列普通值/公式/错误、单个稀疏XFD远列四例实际RED（均未抛FIELD_LIMIT）。最小在SAX c开始、值与公式/错误诊断分配前checkFields(col+1)及本行cells.size()+1，表头与数据同预算；专项10项GREEN，全套含全部四格式及安全合同。不是压垮进程测试，不声称实测OOM。
4. 原始载荷：旧rawPayloadChangeCanReverseTwice在H2规范化对象JSON时旧/新raw实际相等，补明确断言解释其覆盖局限。新内部服务探针用JSON字符串根值保存内部相同对象但空格不同，严格断言DB byte[]/payloadJson旧新不等且双层解码payload语义相等，再实际RED证明首回滚保留新raw。最小只把反向链payload的差异比较改为payloadJson，与恢复字段一致；载荷专项GREEN并断言双反转raw恢复、目录版本4、四次事件，最终全套包括原子审计/版本及并发。HTTP控制器始终从强类型载荷请求构建JSON，不接受任意raw字符串；本缺陷裁决依据内部公开service/历史双层JSON合同，不能外推任意raw HTTP入口。

RED/GREEN标签分别为final-review-f01-red/green、final-review-f02-red/green、final-review-xlsx-red/green、final-review-payload-red/green，各有源SHA、实际退出码及原始双流。环境cwd失败与两次T25超时不算四项产品RED；T25单例正常、整文件累积失败是测试生命周期对照证据，仅补标准自动卸载，未改产品或放宽断言/超时，后端字节保持539验证版本。本轮9文件SHA、37项白名单、395源冻结及4权威命令相关模块映射一致。来源说明和全部六输入均未改；P2原文分列/无BOM约束仍适用，第9节是此前文档修复时点的历史记录。精确增量清单与白名单绑定见final-review-fix-changed-files.json、final-review-fix-verification.json。
'''
report.write_text(text,encoding='utf-8',newline='\n')
drivers=ev/'scripts/runtime-drivers';summaryDrivers=read(ev/'运行驱动源码摘要.json')
for p in sorted((root/'verification/runtime/C08').glob('final_review_*.py')):
    shutil.copy2(p,drivers/p.name);summaryDrivers[p.name]=sha(p)
(ev/'运行驱动源码摘要.json').write_text(json.dumps(summaryDrivers,ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True)
print('PASS final 539/537/2skip; 35 files190 serial; all four authoritative commands match relevant final modules; fixture/index/history/package/static bindings; report/summary/handoff updated')
