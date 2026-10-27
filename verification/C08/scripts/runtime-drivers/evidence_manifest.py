from pathlib import Path
import json,hashlib,shutil,datetime
root=Path.cwd();ev=root/'verification/C08';runtime=root/'verification/runtime/C08';dest=ev/'scripts/runtime-drivers';dest.mkdir(exist_ok=True)
# 只复制本项辅助驱动源码，不复制POM/JSON配置、DB、包、日志、大CSV或产品源码。
drivers={}
for p in runtime.iterdir():
 if p.is_file() and p.suffix in ('.py','.java'):
  shutil.copy2(p,dest/p.name);drivers[p.name]=hashlib.sha256(p.read_bytes()).hexdigest()
(ev/'运行驱动源码摘要.json').write_text(json.dumps(drivers,ensure_ascii=False,indent=2),encoding='utf-8')
excluded={'执行说明.md','证据白名单.json'}
files={p.relative_to(root).as_posix():dict(bytes=p.stat().st_size,sha256=hashlib.sha256(p.read_bytes()).hexdigest()) for p in sorted(ev.rglob('*')) if p.is_file() and p.name not in excluded and not any(term in p.name for term in ['独立审查','根代理','独立复审'])}
(ev/'证据白名单.json').write_text(json.dumps(dict(createdUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='仅C08实现者证据；不包含执行说明/根代理审查文件/白名单自身/ignored运行数据',files=files),ensure_ascii=False,indent=2),encoding='utf-8');print('evidence whitelist',len(files),'files',sum(x['bytes'] for x in files.values()),'bytes; drivers',len(drivers))
