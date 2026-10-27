from pathlib import Path
import subprocess,json,hashlib,sys
root=Path.cwd();base=root/'backend/src/main/java/com/runisys/orbit/spacevisibility'
# 验收夹具不是待格式化源码：先核对交付表，保留输入及来源说明的原始字节，禁止冻结时改BOM/换行。
fixture_root=root/'test-data/reference/catalog/C08'
fixture_bytes={p:p.read_bytes() for p in fixture_root.iterdir() if p.is_file()}
declared=json.loads((fixture_root/'来源与校验.md').read_text(encoding='utf-8').split('```json\n',1)[1].split('\n```',1)[0])['finalDelivery']
assert set(declared)=={p.name for p in fixture_bytes if p.name!='来源与校验.md'},'交付校验表未覆盖全部六个输入'
for name,info in declared.items():
 data=fixture_bytes[fixture_root/name]
 assert len(data)==info['bytes'] and hashlib.sha256(data).hexdigest()==info['sha256'],name+'的长度/SHA与来源说明不符'
 assert data.startswith(b'\xef\xbb\xbf')==info['utf8Bom'],name+'的BOM声明不符'
 if info['lineEndings']=='LF':assert b'\r' not in data,name+'不是声明的LF'
print('FIXTURE_CHECK_PASS: 六个输入长度/SHA/BOM/换行匹配，七个目录文件均按原字节保留',flush=True)
if '--check-fixtures-only' in sys.argv:sys.exit(0)
files=[base/'application/space/catalog'/name for name in ['CatalogFileParser.java','CatalogRowNormalizer.java','parser/CsvCatalogReader.java','parser/JsonCatalogReader.java','parser/XlsxCatalogReader.java']]
files += [base/'infrastructure/space/catalog/CatalogWriteRepository.java']
files += [root/'backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog'/name for name in ['CatalogResourceBoundaryTest.java','CatalogPaginationOrderingTest.java']]
files += [base/'api/space/catalog/CatalogJson.java',root/'backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogHttpTest.java',root/'backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogNumericResourceTest.java']
cp='C:/Users/Administrator/.m2/repository/com/google/googlejavaformat/google-java-format/1.7/google-java-format-1.7.jar;C:/Users/Administrator/.m2/repository/com/google/errorprone/javac-shaded/9+181-r4173-1/javac-shaded-9+181-r4173-1.jar;C:/Users/Administrator/.m2/repository/com/google/guava/guava/32.1.3-jre/guava-32.1.3-jre.jar'
subprocess.run(['C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/java.exe','-cp',cp,'com.google.googlejavaformat.java.Main','--aosp','--replace',*[str(p) for p in files]],check=True)
files += [root/p for p in ['frontend/src/api/types.ts','frontend/src/components/TaskResultDetailDrawer.vue','frontend/src/components/TaskResultDetailDrawer.spec.ts','frontend/src/components/catalog/CatalogDiff.vue','frontend/src/components/catalog/CatalogDiff.spec.ts','README.md','docs/接口文档.md','docs/空间目录HTTP使用说明.md','docs/空间目录使用与部署说明.md']]
files += [root/p for p in ['frontend/src/api/catalog.ts','frontend/src/components/catalog/CatalogBatchRows.vue','frontend/src/components/catalog/CatalogBatchRows.spec.ts']]
files += list(fixture_bytes)
for p in files:
 if p.parent!=fixture_root and p.suffix not in ('.xlsx',):p.write_text(p.read_text(encoding='utf-8-sig').replace('\r\n','\n').replace('\r','\n'),encoding='utf-8',newline='\n')
assert all(p.read_bytes()==data for p,data in fixture_bytes.items()),'冻结不得重写任何夹具或来源说明'
from sys import path
path.insert(0,str(root/'verification/C08/scripts'))
from run_command import sources
snapshot=sources();(root/'verification/C08/最终冻结源码.json').write_text(json.dumps(snapshot,ensure_ascii=False,indent=2),encoding='utf-8')
(root/'verification/C08/源码白名单.json').write_text(json.dumps({p.relative_to(root).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in files},ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True);print('FROZEN',len(snapshot),'mapped files;',len(files),'whitelist; UTF-8/LF; no dependency/lock change',flush=True)
