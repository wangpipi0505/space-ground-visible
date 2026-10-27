"""C09 UTC 修复封存：保留首轮 JSON 兼容包，独立映射本轮源码、证据及新 JAR。"""
from pathlib import Path
import json,zipfile
import verify_epoch_backend as v
ROOT=v.ROOT;EV=v.EV
info=json.loads((EV/'epoch-build-location.json').read_text('utf-8'));jar=Path(info['build'])/'space-target-visible-1.0.0-SNAPSHOT.jar';sources=v.sources()
labels=['epoch-red','epoch-green','epoch-reader-red','epoch-reader-config-red','epoch-final-green','epoch-java8-full','epoch-isolated-package']
commands={k:json.loads((EV/(k+'-command.json')).read_text('utf-8')) for k in labels}
for k in ['epoch-final-green','epoch-java8-full','epoch-isolated-package']:
    assert commands[k]['exitCode']==0 and commands[k]['sourcesUnchanged'] and commands[k]['sourcesBefore']==sources
classes=[]
with zipfile.ZipFile(jar) as z:
    for name in z.namelist():
        if name.startswith('BOOT-INF/classes/') and name.endswith('.class'): classes.append(int.from_bytes(z.read(name)[6:8],'big'))
assert classes and all(x==52 for x in classes)
whitelist=[p for p in sources if p.endswith(('DemoDataInitializer.java','DemoDataInitializerTest.java','CatalogWriteRepository.java','CatalogRepository.java','CatalogWriteServiceTest.java','CatalogJdbcUtcTest.java')) or p=='backend/src/main/resources/application.yml']
result=dict(sources=sources,sourceWhitelist={p:sources[p] for p in whitelist},jarPath=str(jar),jarSha256=v.sha(jar),pomPath=info['pom'],pomSha256=v.sha(Path(info['pom'])),allProductClassMajor52=True,productClassCount=len(classes),commands={k:dict(file=k+'-command.json',exitCode=c['exitCode'],counts=c['counts'],sourcesUnchanged=c['sourcesUnchanged']) for k,c in commands.items()},packageTestsExplicitlySkipped=True,frontendUnchangedNotRerun=True,priorJsonOnlyJar='implementer-frozen.json',actualMysqlVerification='根代理独占，边界回归不是MySQL实机')
(EV/'epoch-implementer-frozen.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
files=[EV/'epoch-build-location.json',EV/'epoch-implementer-frozen.json',EV/'UTC兼容实施报告.md',EV/'scripts/verify_epoch_backend.py',EV/'scripts/finalize_epoch_backend.py']
for label in labels: files.extend(EV.glob(label+'-*'))
entries=[]
for p in files:
    for f in ([p] if p.is_file() else p.rglob('*')):
        if f.is_file(): entries.append(dict(path=f.relative_to(ROOT).as_posix(),sha256=v.sha(f)))
(EV/'epoch-implementer-evidence-whitelist.json').write_text(json.dumps(entries,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps({k:result[k] for k in ['jarPath','jarSha256','productClassCount','commands']},ensure_ascii=False,indent=2))
