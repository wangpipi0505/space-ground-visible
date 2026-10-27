"""审计摘要两源修复的模块绑定/最终报告收口，保留全部前轮原始证据。"""
from pathlib import Path
import datetime,hashlib,json,shutil,subprocess,sys,xml.etree.ElementTree as ET
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'));from run_command import sources
read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
current=sources();frozen=read(ev/'audit-final-frozen.json');assert current==read(ev/'最终冻结源码.json')
before=read(ev/'audit-fix-before-最终冻结源码.json');front=lambda v:{k:s for k,s in v.items() if k.startswith('frontend/')};assert front(before)==front(current)
labels=['audit-final-java8-full','final-review-frontend-full-cleanup','final-review-frontend-build','audit-final-isolated-package'];commands={label:read(ev/(label+'-command.json')) for label in labels}
for label,m in commands.items():
    prefix='frontend/' if 'frontend' in label else 'backend/';select=lambda d:{k:v for k,v in d.items() if k.startswith(prefix)}
    assert m['exitCode']==0 and m['sourcesUnchanged'] and select(m['sourcesAfter'])==select(current)
package=read(ev/'package-runtime-audit-final.json');oldPackage=read(ev/'package-runtime-final-review.json');assert sha(Path(package['jarPath']))==package['jarSha256'] and package['frontendManifest']==oldPackage['frontendManifest'] and package['gateway']==oldPackage['gateway']
cmd=commands['audit-final-java8-full'];start=datetime.datetime.fromisoformat(cmd['startUtc']).timestamp();end=datetime.datetime.fromisoformat(cmd['endUtc']).timestamp();info=read(root/'verification/runtime/C08/final-review-runtime.json');reports=[];skipped=[];counts=dict(tests=0,failures=0,errors=0,skipped=0)
for p in sorted((Path(info['build'])/'surefire-reports').glob('TEST-*.xml')):
    assert start-2<=p.stat().st_mtime<=end+2;xml=ET.parse(p).getroot();row=dict(file=str(p),sha256=sha(p),**{k:int(xml.get(k,'0')) for k in counts});reports.append(row)
    for k in counts:counts[k]+=row[k]
    for case in xml.findall('testcase'):
        if case.find('skipped') is not None:skipped.append(dict(classname=case.get('classname'),name=case.get('name'),reason=case.find('skipped').get('message')))
assert counts==dict(tests=539,failures=0,errors=0,skipped=2) and len(reports)==104;counts['passed']=537
summary=read(ev/'audit-fix-before-最终验证摘要.json');summary.update(backendCounts=counts,skipped=skipped,onlyCommandWindowReports=reports,sourceFingerprint=frozen['sourceFingerprint'],isolatedPomSha256=package['isolatedPomSha256'],authoritativeCommands=[label+'-command.json' for label in labels],frontendUnchangedSince190=True,auditSummaryPayloadExactlyMarkedTwice=True)
(ev/'最终验证摘要.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
handoff=dict(package,sourceWhitelistCount=37,moduleEvidence={label:{**{k:m[k] for k in ['exitCode','startUtc','endUtc','elapsedSeconds','sourcesUnchanged']},'relevantModuleShaMatchesFinal':True} for label,m in commands.items()},authoritativeCommands=summary['authoritativeCommands'],focusedBrowserEvidence='final-review-browser-static-complete-command.json',frontendAndBrowserNotRerun=True,priorCapacityEvidence='numeric-final-capacity-sample-command.json')
(ev/'最终运行交接.json').write_text(json.dumps(handoff,ensure_ascii=False,indent=2),encoding='utf-8')
report=ev/'实现报告.md';text=report.read_text(encoding='utf-8');old=read(ev/'audit-fix-before-最终运行交接.json')
for field in ['sourceFingerprint','backendFingerprint']:text=text.replace(old[field],frozen[field],1)
tableStart=text.index('| 命令标签 |',text.index('## 6. '));tableEnd=text.index('\n\n后端Java8',tableStart)
table='| 命令标签 | 时长 | UTC时间窗 |\n| --- | --- | --- |\n'+'\n'.join(f"| `{label}` | {m['elapsedSeconds']:.3f}s | `{m['startUtc']}` → `{m['endUtc']}` |" for label,m in commands.items());text=text[:tableStart]+table+text[tableEnd:]
text=text.replace('（后端539完成后仅App测试清理改变前端）','（审计末轮只变后端两文件，前端190/构建沿用完全相同前端模块字节）')
text=text.replace(oldPackage['jarSha256'],package['jarSha256'],1).replace('后端loopback18088 PID **'+str(oldPackage['backend']['pid'])+'**','后端loopback18088 PID **'+str(package['backend']['pid'])+'**',1).replace(oldPackage['jarPath'],package['jarPath'],1)
text=text.replace('最终运行产物权威元数据为 `package-runtime-final-review.json`','最终运行产物权威元数据为 `package-runtime-audit-final.json`',1)
white=read(ev/'源码白名单.json');start=text.index('| 文件 | SHA256 |',text.index('## 8. '));end=text.index('\n\nMySQL/',start);text=text[:start]+'| 文件 | SHA256 |\n| --- | --- |\n'+'\n'.join('| `'+p+'` | `'+v+'` |' for p,v in white.items())+text[end:]
text+='''

## 11. 原文本反向变更的审计字段摘要补齐

目录/规划复审共同指出changedFields仍按payload语义比较。本轮只修改CatalogWriteService和CatalogPayloadWriteTest，前端/HTTP/规划冻结/目录字段合同均未变；开工前冻结/37白名单/报告/摘要/交接及两份根代理核验原件已保存audit-fix-before-*。

audit-payload-red-assertions是实质RED：严格保留旧/新DB原文不等与语义树相等、双反转恢复/版本4/事件4，再用两个实际逆批次ID查询ZG_CATALOG_CHANGE_LOG.CHANGED_FIELDS_；两条DB摘要均为[]而应精确为["payload"]，SoftAssertions同时报告两项失败。首草稿audit-payload-red因局部变量绑错方法编译失败，保留原件，明确不算产品RED。

最小修复只在changedFields将payload比较键映射到payloadJson，输出标签仍payload，其他字段仍按原键。audit-payload-green载荷专项9项通过，两次逆批次数据库摘要恰为payload；审计原子失败/无变更/并发等原专项与最终完整539项全部重新运行。末轮539=537实际通过/2既有Windows符号链接权限skip、0失败/错误，104份XML均来自audit-final-java8-full真实UTC窗口；同源audit-final-isolated-package打包并用audit-final-package-start真实启动新JAR。

前端模块SHA与190项/构建完全一致，不重跑前端、浏览器、四格式或容量。已验证的静态manifest、前端根与网关PID54384保持，只有旧自有18088/PID59884经当前PID/端口/确切旧JAR命令核对后被替换；外部18080/18086及C07端口实际拥有者前后严格一致，未停止任何外部服务。新JAR/源SHA/健康/旧任务冻结快照及结果不变见package-runtime-audit-final.json；新后端包单独放在Temp的audit-final/backend，静态仍用原delivery/frontend，不覆盖旧包或锁定主target JAR，也未mvn clean。

新冻结仍395源/37白名单，只两后端文件SHA改变。4条权威命令按相关模块逐项匹配最终冻结；前轮所有命令/原始双流保留，根代理当前核验文件不由实现者刷新。验收驱动原51项加本轮5项保存源/校验清单audit-final-drivers.json（共56项），运行驱动摘要同步。精确增量与最终证据核验见audit-fix-changed-files.json、audit-final-verification.json。本项未git add/提交/标签或推进D，交根代理定点复审。
'''
text=text.replace('本轮只修四个已验证问题，产品/测试改变9文件', '前轮全分支审查修复四个已验证问题，产品/测试改变9文件')
text=text.replace('；新交付根 `'+oldPackage['deliveryRoot']+'`', '；静态交付根仍为 `'+oldPackage['deliveryRoot']+'`')
report.write_text(text,encoding='utf-8',newline='\n')
drivers=read(ev/'运行驱动源码摘要.json')
for p in sorted((root/'verification/runtime/C08').glob('audit_*.py')):shutil.copy2(p,ev/'scripts/runtime-drivers'/p.name);drivers[p.name]=sha(p)
(ev/'运行驱动源码摘要.json').write_text(json.dumps(drivers,ensure_ascii=False,indent=2),encoding='utf-8')
allDrivers={p.relative_to(root).as_posix():sha(p) for p in sorted((ev/'scripts').rglob('*')) if p.is_file()};assert len(allDrivers)==56,len(allDrivers)
(ev/'audit-final-drivers.json').write_text(json.dumps(allDrivers,ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True);print('PASS audit539/537/2skip, unchanged frontend190/build/static/gateway, two-source/37 whitelist bindings, report/summary/handoff and56 driver hashes')
