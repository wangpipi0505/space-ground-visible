"""封存本实施者的源码、命令证据和独立 JAR 映射，不包含根代理数据库验收产物。"""
from pathlib import Path
import hashlib,json,zipfile
import verify_backend as v
ROOT=v.ROOT; EV=v.EV
info=json.loads((EV/'build-location.json').read_text('utf-8')); jar=Path(info['build'])/'space-target-visible-1.0.0-SNAPSHOT.jar'
source=v.sources(); classes=[]
with zipfile.ZipFile(jar) as archive:
    for name in archive.namelist():
        if name.startswith('BOOT-INF/classes/') and name.endswith('.class'):
            data=archive.read(name); classes.append(dict(name=name,major=int.from_bytes(data[6:8],'big')))
assert classes and all(c['major']==52 for c in classes)
commands={label:json.loads((EV/(label+'-command.json')).read_text('utf-8')) for label in ['mysql-red','mysql-red-corrected','mysql-green','java8-full','isolated-package']}
assert all(c['sourcesUnchanged'] for c in commands.values())
assert all(commands[k]['sourcesBefore']==source for k in ['mysql-green','java8-full','isolated-package'])
assert commands['mysql-red-corrected']['exitCode']==1 and all(commands[k]['exitCode']==0 for k in ['mysql-green','java8-full','isolated-package'])
result=dict(sources=source,jarPath=str(jar),jarSha256=v.sha(jar),pomPath=info['pom'],pomSha256=v.sha(Path(info['pom'])),allProductClassMajor52=True,productClassCount=len(classes),commands={k:dict(file=k+'-command.json',exitCode=c['exitCode'],counts=c['counts']) for k,c in commands.items()},packageTestsExplicitlySkipped=True,frontendUnchangedNotRerun=True,realMysqlAcceptance='根代理负责，单元测试替代JDBC边界不冒充MySQL实机',sourceWhitelist=[p for p in source if p.endswith(('DemoDataInitializer.java','DemoDataInitializerTest.java'))])
(EV/'implementer-frozen.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
files=[EV/'初始化兼容实施报告.md',EV/'build-location.json',EV/'implementer-frozen.json',*EV.joinpath('scripts').glob('*.py')]
for label in commands:
    files.extend(EV.glob(label+'-*'))
entries=[]
for p in files:
    for f in ([p] if p.is_file() else p.rglob('*')):
        if f.is_file(): entries.append(dict(path=f.relative_to(ROOT).as_posix(),sha256=v.sha(f)))
(EV/'implementer-evidence-whitelist.json').write_text(json.dumps(entries,ensure_ascii=False,indent=2),encoding='utf-8')
print(json.dumps({k:result[k] for k in ['jarPath','jarSha256','productClassCount','commands']},ensure_ascii=False,indent=2))
