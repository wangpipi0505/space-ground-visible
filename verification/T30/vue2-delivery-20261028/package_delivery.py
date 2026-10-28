"""按指定旧交付结构更新Vue2源码、文档、可搬迁依赖和dist，并验证最终ZIP。"""
from collections import Counter
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import subprocess
import zipfile


ROOT = Path(__file__).resolve().parents[3]
EVIDENCE = ROOT / 'verification/T30/vue2-delivery-20261028'
OLD = ROOT / 'output/deliverables/20261023-144356/space-ground-visible-vue2-source-dist'
STAMP = datetime.now(timezone(timedelta(hours=8))).strftime('%Y%m%d-%H%M%S')
DELIVERY = ROOT / 'output/deliverables' / STAMP
PACKAGE = DELIVERY / 'space-ground-visible-vue2-source-dist'
RUN = ROOT / 'verification/runtime/vue2-delivery-20261028' / STAMP
NODE = ROOT / 'verification/runtime/A19/node-v14.21.3-win-x64/node.exe'
PNPM = ROOT / 'verification/runtime/A19/pnpm7/package/bin/pnpm.cjs'
JAVA = Path('C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot')
CACHE_NAMES = {'.vite', '.vitest', '.cache'}
# 数据转储虽已受Git管理，仍含业务与计算记录；产品交付仅保留schema和导出工具。
EXCLUDED_SOURCE = {'backend/db/mysql/data.sql', 'backend/db/dameng/data.sql'}


def digest(path):
    """流式校验大星历、依赖和ZIP，不把完整交付包同时载入内存。"""
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def save(name, value):
    (EVIDENCE / name).write_bytes((json.dumps(value, ensure_ascii=False, indent=2) + '\n').encode('utf-8'))


def execute(name, args, cwd):
    """命令使用显式Java8/Node14环境，保存实际双流和退出码；失败立即停止打包。"""
    import time
    env = dict(os.environ)
    env['JAVA_HOME'] = str(JAVA)
    env['PATH'] = str(NODE.parent) + os.pathsep + str(JAVA / 'bin') + os.pathsep + env['PATH']
    env['MAVEN_OPTS'] = '-Dfile.encoding=UTF-8'
    env.pop('NODE_PATH', None)
    env['NO_COLOR'] = '1'
    start = time.monotonic()
    result = subprocess.run([str(arg) for arg in args], cwd=cwd, env=env,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                            creationflags=subprocess.CREATE_NO_WINDOW)
    streams = {}
    for stream, content in [('stdout', result.stdout), ('stderr', result.stderr)]:
        target = EVIDENCE / (STAMP + '-' + name + '-' + stream + '.txt')
        target.write_bytes(content)
        streams[stream + 'Sha256'] = digest(target)
    save(STAMP + '-' + name + '-command.json', {
        'args': [str(arg) for arg in args], 'cwd': str(cwd), 'exitCode': result.returncode,
        'durationSec': time.monotonic() - start, **streams,
    })
    assert result.returncode == 0, name + '失败，查看本轮原始双流'
    print(name + ': PASS', flush=True)


def is_link(path):
    """Windows Junction与符号链接均不进入依赖交付，避免解压后引用本机目录。"""
    return path.is_symlink() or bool(getattr(path.stat(follow_symlinks=False), 'st_file_attributes', 0) & 0x400)


def tree_files(folder):
    """只枚举物理文件；不包含安装缓存和含本机store路径的pnpm元数据。"""
    files = {}
    for parent, dirs, names in os.walk(folder, followlinks=False):
        dirs[:] = [name for name in dirs if name not in CACHE_NAMES]
        for name in dirs + names:
            assert not is_link(Path(parent) / name), '发现目录链接：' + str(Path(parent) / name)
        for name in names:
            path = Path(parent) / name
            relative = path.relative_to(folder).as_posix()
            if relative in {'frontend/node_modules/.modules.yaml', 'frontend/node_modules/.package-lock.json',
                            'frontend/node_modules/.pnpm/lock.yaml'}:
                continue
            files[relative] = path
    return files


def source_names():
    """产品源码采用Git受控文件白名单；文档名单沿用用户指定旧交付目录。"""
    tracked = subprocess.check_output(['git', 'ls-files', '-z'], cwd=ROOT).decode('utf-8').split('\0')[:-1]
    result = []
    for name in tracked:
        if name in EXCLUDED_SOURCE:
            continue
        if not name.startswith(('backend/', 'frontend/')):
            continue
        parts = PurePosixPath(name).parts
        if set(parts) & {'test', 'tests', '__tests__', 'verification', 'test-data', 'target',
                         'node_modules', 'dist', 'storage', 'logs', '.git', '.idea', '.vscode'}:
            continue
        if re.search(r'\.(spec|test)\.[^/]+$', name) or PurePosixPath(name).name.startswith('vitest.config.'):
            continue
        result.append(name)
    docs = [path.relative_to(OLD).as_posix() for path in (OLD / 'docs').rglob('*') if path.is_file()]
    for name in docs:
        assert name in tracked, '旧文档缺少受控来源：' + name
    return sorted(result + docs + ['源码包说明.md'])


def prepare():
    assert OLD.is_dir() and NODE.is_file() and PNPM.is_file()
    assert subprocess.check_output(['git', 'branch', '--show-current'], cwd=ROOT, text=True).strip() == 'codex/vue2-js-node14'
    DELIVERY.mkdir(parents=True, exist_ok=False)
    PACKAGE.mkdir()
    RUN.mkdir(parents=True, exist_ok=False)
    # 旧包只读复用其离线库，主程序/文档全部取当前受控源码，不沿用旧业务实现。
    old_archives = {path.name: digest(path) for path in OLD.parent.glob('*.zip')}
    source = {}
    for name in source_names():
        path = ROOT / name
        assert path.is_file() and not is_link(path)
        destination = PACKAGE / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(path, destination)
        source[name] = digest(path)
    old_repo = OLD / 'backend/maven-repository'
    repo_files = tree_files(old_repo)
    shutil.copytree(old_repo, PACKAGE / 'backend/maven-repository')
    execute('workspace-build', [NODE, PNPM, 'build'], ROOT / 'frontend')
    execute('portable-install', [NODE, PNPM, 'install', '--offline', '--frozen-lockfile',
            '--config.node-linker=hoisted', '--config.extend-node-path=false', '--package-import-method=copy'], PACKAGE / 'frontend')
    assert digest(PACKAGE / 'frontend/pnpm-lock.yaml') == digest(ROOT / 'frontend/pnpm-lock.yaml')
    execute('portable-build', [NODE, PNPM, 'build'], PACKAGE / 'frontend')
    assert all(digest(PACKAGE / 'backend/maven-repository' / name) == digest(path)
               for name, path in repo_files.items())
    save('source-manifest.json', {'businessBaseline': '8f24e19', 'sourceFiles': source,
                                 'mavenRepositoryFiles': len(repo_files), 'mavenRepositoryCopiedExactly': True})
    return old_archives


def package():
    dist = DELIVERY / 'dist.zip'
    with zipfile.ZipFile(dist, 'x', zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for name, path in sorted(tree_files(PACKAGE / 'frontend/dist').items()):
            archive.write(path, 'dist/' + name)
    shutil.copy2(dist, PACKAGE / 'dist.zip')
    files = tree_files(PACKAGE)
    assert not EXCLUDED_SOURCE.intersection(files), '交付中不得包含数据库运行数据转储'
    for name, path in files.items():
        if name.startswith(('frontend/node_modules/', 'backend/maven-repository/')):
            if name.startswith('frontend/node_modules/.bin/'):
                data = path.read_bytes()
                assert b'G:\\5-YG' not in data and b'G:/5-YG' not in data, name
            continue
        parts = PurePosixPath(name).parts
        assert not set(parts) & {'test', 'tests', 'verification', 'test-data', 'target', 'logs', 'storage', '.git'}, name
        assert not any(part.startswith('.env') or part.startswith('application-local') for part in parts), name
        assert not name.endswith(('.log', '.mv.db', '.trace.db')), name
        if path.suffix in {'.yml', '.yaml'}:
            for line in path.read_text(encoding='utf-8').splitlines():
                if re.match(r'^\s*password:', line):
                    value = line.split(':', 1)[1].strip()
                    assert not value or value.startswith('${'), '拒绝打包明文口令：' + name
    complete = DELIVERY / 'space-ground-visible-vue2-source-dist.zip'
    with zipfile.ZipFile(complete, 'x', zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for name, path in sorted(files.items()):
            archive.write(path, name)
    records = []
    for kind, path in [('dist', dist), ('complete', complete)]:
        with zipfile.ZipFile(path) as archive:
            names = archive.namelist()
            assert len(names) == len(set(names))
            expected = {('dist/' + name): source for name, source in tree_files(PACKAGE / 'frontend/dist').items()} if kind == 'dist' else files
            assert set(names) == set(expected)
            # 完整读取每个成员同时触发ZIP自身CRC检查，再与准备目录逐字节比较。
            for name, source in expected.items():
                assert archive.read(name) == source.read_bytes(), name
        records.append({'kind': kind, 'path': str(path), 'bytes': path.stat().st_size, 'sha256': digest(path)})
    assert digest(dist) == digest(PACKAGE / 'dist.zip')
    result = {'deliveryDirectory': str(DELIVERY), 'packageDirectory': str(PACKAGE), 'runtimeDirectory': str(RUN),
              'archives': records, 'fileCount': len(files), 'groups': dict(Counter(name.split('/')[0] for name in files)),
              'crcPassed': True, 'allBytesMatched': True, 'duplicateEntries': False, 'links': False}
    save('package-result.json', result)
    print('ZIP CRC与逐文件字节核验通过：' + str(DELIVERY), flush=True)
    return result


def verify(record):
    complete = Path(next(item['path'] for item in record['archives'] if item['kind'] == 'complete'))
    relocated = RUN / 'relocated-extraction'
    relocated.mkdir()
    with zipfile.ZipFile(complete) as archive:
        for name in archive.namelist():
            p = PurePosixPath(name)
            assert not p.is_absolute() and '..' not in p.parts and ':' not in name
        archive.extractall(relocated)
    lock = digest(relocated / 'frontend/pnpm-lock.yaml')
    execute('extracted-frontend-build', [NODE, PNPM, 'build'], relocated / 'frontend')
    assert digest(relocated / 'frontend/pnpm-lock.yaml') == lock
    scripts = list((relocated / 'frontend/dist/assets').glob('*.js'))
    assert sum(path.read_text(encoding='utf-8').count('Vue.js v2.7.16') for path in scripts) == 1
    assert any('payload-group-select' in path.read_text(encoding='utf-8') for path in scripts)
    # 源码包按旧结构不含测试；使用随包settings及Maven库，跳过测试编译并实际离线构建。
    execute('extracted-backend-build', ['mvn.cmd', '-B', '-o', '-s', 'maven-settings.xml', '-gs', 'maven-settings.xml',
            '-Dmaven.repo.local=./maven-repository', '-Dmaven.test.skip=true', 'clean', 'package'], relocated / 'backend')
    jar = relocated / 'backend/target/space-target-visible-1.0.0-SNAPSHOT.jar'
    with zipfile.ZipFile(jar) as archive:
        prefix = 'BOOT-INF/classes/com/runisys/orbit/spacevisibility/api/ballistic/'
        assert prefix + 'BallisticVisibilityResponse.class' in archive.namelist()
    static = RUN / 'static-preview'
    static.mkdir()
    with zipfile.ZipFile(DELIVERY / 'dist.zip') as archive:
        archive.extractall(static)
    save('extraction-verification.json', {'extractionDirectory': str(relocated), 'frontendBuildExit': 0,
         'installedAfterExtraction': False, 'lockUnchanged': True, 'vueRuntimeCount': 1, 'groupSelectorIncluded': True,
         'backendOfflineBuildExit': 0, 'backendTestsNotIncluded': True, 'jar': str(jar), 'jarSha256': digest(jar),
         'staticPreviewDirectory': str(static / 'dist')})
    print('异目录前端无重装构建、后端离线构建均通过。', flush=True)


if __name__ == '__main__':
    previous = prepare()
    result = package()
    verify(result)
    assert all(digest(OLD.parent / name) == value for name, value in previous.items())
    save('old-archives-unchanged.json', previous)
    print(json.dumps(result['archives'], ensure_ascii=False), flush=True)
