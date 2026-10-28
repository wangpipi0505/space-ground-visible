"""只读核对最终交付、真实下载结构及原有服务；运行响应不写入受控证据。"""
import hashlib
import json
from pathlib import Path
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[3]
EVIDENCE = ROOT / 'verification/T30/vue2-delivery-20261028'
package = json.loads((EVIDENCE / 'package-result.json').read_text(encoding='utf8'))
extraction = json.loads((EVIDENCE / 'extraction-verification.json').read_text(encoding='utf8'))
manifest = json.loads((EVIDENCE / 'source-manifest.json').read_text(encoding='utf8'))
run = Path(package['runtimeDirectory'])

def sha(path):
    with Path(path).open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()

def shapes(value):
    """数组忽略长度和下标，比较每条对象路径字段集合及非空值类型。"""
    objects, types = {}, {}
    def visit(item, path):
        types.setdefault(path, set())
        if isinstance(item, dict):
            types[path].add('object')
            objects.setdefault(path, set()).add(tuple(sorted(item)))
            for key, child in item.items():
                visit(child, path + '.' + key)
        elif isinstance(item, list):
            types.setdefault(path, set()).add('array')
            for child in item:
                visit(child, path + '[]')
        elif item is not None:
            kind = 'boolean' if isinstance(item, bool) else 'number' if isinstance(item, (int, float)) else 'string'
            types.setdefault(path, set()).add(kind)
    visit(value, '$')
    return objects, types

archive = Path(next(item['path'] for item in package['archives'] if item['kind'] == 'complete'))
with zipfile.ZipFile(archive) as complete:
    names = set(complete.namelist())
    assert not {'backend/db/mysql/data.sql', 'backend/db/dameng/data.sql'} & names
    for name, value in manifest['sourceFiles'].items():
        assert sha(ROOT / name) == value
        assert hashlib.sha256(complete.read(name)).hexdigest() == value
    assert 'types.ts' not in complete.read('docs/openapi/openapi.json').decode('utf8')
    assert 'types.ts' not in complete.read('docs/接口文档.md').decode('utf8')

baseline = ROOT / 'backend/target/vue2-ground-output-20261028/space-target-visible-1.0.0-SNAPSHOT.jar'
with zipfile.ZipFile(baseline) as before, zipfile.ZipFile(extraction['jar']) as after:
    class_names = {name for name in before.namelist() if name.startswith('BOOT-INF/classes/') and name.endswith('.class')}
    assert class_names == {name for name in after.namelist() if name.startswith('BOOT-INF/classes/') and name.endswith('.class')}
    assert all(before.read(name) == after.read(name) for name in class_names)

download = run / 'ground-downloaded.json'
expected = json.loads((ROOT / 'test-data/a.json').read_text(encoding='utf8'))
actual = json.loads(download.read_text(encoding='utf8'))
expected_objects, expected_types = shapes(expected)
actual_objects, actual_types = shapes(actual)
assert expected_objects == actual_objects
assert expected_types.keys() == actual_types.keys()
nullable_differences = []
for path in expected_types:
    if expected_types[path] and actual_types[path]:
        assert expected_types[path] == actual_types[path], path
    elif expected_types[path] != actual_types[path]:
        # a示例使用旧中文锥角，标准SPACE/GROUND按合同将锥角摘要写为null。
        assert '.visibilityConstraint.' in path and path.rsplit('.', 1)[1] in {
            'halfConeAngleDeg', 'innerConeAngleDeg', 'outerConeAngleDeg', 'fullConeAngleDeg'}, path
        nullable_differences.append(path)
browser = json.loads((run / 'ground-ui-summary.json').read_text(encoding='utf8'))
assert browser['downloadEqualsHttpBytes'] and browser['pageErrors'] == []
health = {}
for url in ['http://127.0.0.1:8080/api/v1/space/health', 'http://127.0.0.1:5173/']:
    request = urllib.request.Request(url, headers={'Accept': 'text/html' if url.endswith('/') else 'application/json'})
    with urllib.request.urlopen(request, timeout=10) as response:
        health[url] = response.status
    assert health[url] == 200

summary = {'deliveryDirectory': package['deliveryDirectory'],
    'sourceFilesMatchArchiveAndWorkspace': len(manifest['sourceFiles']),
    'databaseDumpsExcluded': True, 'vue2DocumentationPathsCorrect': True,
    'compiledApplicationClassesEqualToTestedBusinessBaseline': len(class_names),
    'browser': {key: browser[key] for key in ['actualUiCalculation', 'mocked', 'vue', 'status', 'groups',
               'downloadFilename', 'downloadBytes', 'downloadEqualsHttpBytes', 'pageErrors']},
    'downloadSha256': sha(download), 'aJsonSha256': sha(ROOT / 'test-data/a.json'),
    'aStructureComparison': {'matches': True, 'objectPaths': len(actual_objects), 'valuePaths': len(actual_types),
        'nullableConstraintPaths': nullable_differences,
        'notes': '层级和字段集合完全一致；双方非空值类型一致；标准载荷按既有合同将旧锥角摘要置null。'},
    'originalServiceHealth': health,
    'finalArchives': [{**item, 'sha256Rechecked': sha(item['path'])} for item in package['archives']]}
assert all(item['sha256'] == item['sha256Rechecked'] for item in summary['finalArchives'])
(EVIDENCE / 'final-verification.json').write_bytes((json.dumps(summary, ensure_ascii=False, indent=2) + '\n').encode('utf8'))
print(json.dumps(summary, ensure_ascii=False, indent=2))
