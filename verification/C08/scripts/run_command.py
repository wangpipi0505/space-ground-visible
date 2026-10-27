"""C08 命令证据驱动：保存实际 argv、UTC、双流及执行前后被测源码 SHA。"""
from pathlib import Path
import datetime, hashlib, json, os, subprocess, sys, time

ROOT = Path(__file__).resolve().parents[3]
EV = ROOT / 'verification/C08'
JAVA = Path('C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot')

def sources():
    paths = [*ROOT.joinpath('backend/src').rglob('*'), *ROOT.joinpath('frontend/src').rglob('*'), ROOT/'backend/pom.xml']
    paths += [p for p in ROOT.joinpath('frontend').iterdir() if p.is_file() and (p.name in ('package.json', 'pnpm-lock.yaml', 'package-lock.json') or p.name.startswith(('vite.config.', 'vitest.config.', 'tsconfig')))]
    paths += [ROOT/p for p in ('README.md', 'docs/接口文档.md', 'docs/空间目录HTTP使用说明.md', 'docs/空间目录使用与部署说明.md', 'docs/openapi/openapi.json')]
    paths += [*ROOT.joinpath('test-data/reference/catalog/C08').rglob('*')]
    return {p.relative_to(ROOT).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(set(paths)) if p.is_file()}

def run(label, argv, cwd=ROOT):
    EV.mkdir(exist_ok=True)
    before = sources()
    meta = {'startUtc':datetime.datetime.now(datetime.timezone.utc).isoformat(), 'command':subprocess.list2cmdline(argv), 'actualArgv':argv, 'cwd':str(cwd), 'sources':before}
    env = dict(os.environ, JAVA_HOME=str(JAVA)); env['PATH'] = str(JAVA/'bin') + os.pathsep + env['PATH']
    started = time.perf_counter()
    with (EV/(label+'-stdout.bin')).open('wb') as out, (EV/(label+'-stderr.bin')).open('wb') as err:
        result = subprocess.run(argv, cwd=cwd, stdout=out, stderr=err, env=env)
    meta.update(endUtc=datetime.datetime.now(datetime.timezone.utc).isoformat(), elapsedSeconds=time.perf_counter()-started, exitCode=result.returncode, sourcesAfter=sources())
    meta['sourcesUnchanged'] = before == meta['sourcesAfter']
    (EV/(label+'-command.json')).write_text(json.dumps(meta, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps(dict(label=label,exitCode=meta['exitCode'],elapsedSeconds=meta['elapsedSeconds'],sourcesUnchanged=meta['sourcesUnchanged']), ensure_ascii=False), flush=True)
    return result.returncode

if __name__ == '__main__':
    sys.exit(run(sys.argv[1], sys.argv[3:], ROOT/sys.argv[2]))
