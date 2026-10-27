from pathlib import Path
import subprocess,json,hashlib,sys
root=Path.cwd();base=root/'backend/src/main/java/com/runisys/orbit/spacevisibility'
files=[base/'application/space/catalog'/name for name in ['CatalogFileParser.java','CatalogRowNormalizer.java','parser/CsvCatalogReader.java','parser/JsonCatalogReader.java','parser/XlsxCatalogReader.java']]
files += [base/'infrastructure/space/catalog/CatalogWriteRepository.java']
files += [root/'backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog'/name for name in ['CatalogResourceBoundaryTest.java','CatalogPaginationOrderingTest.java']]
files += [base/'api/space/catalog/CatalogJson.java',root/'backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogHttpTest.java',root/'backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogNumericResourceTest.java']
cp='C:/Users/Administrator/.m2/repository/com/google/googlejavaformat/google-java-format/1.7/google-java-format-1.7.jar;C:/Users/Administrator/.m2/repository/com/google/errorprone/javac-shaded/9+181-r4173-1/javac-shaded-9+181-r4173-1.jar;C:/Users/Administrator/.m2/repository/com/google/guava/guava/32.1.3-jre/guava-32.1.3-jre.jar'
subprocess.run(['C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/java.exe','-cp',cp,'com.google.googlejavaformat.java.Main','--aosp','--replace',*[str(p) for p in files]],check=True)
files += [root/p for p in ['frontend/src/api/types.ts','frontend/src/components/TaskResultDetailDrawer.vue','frontend/src/components/TaskResultDetailDrawer.spec.ts','frontend/src/components/catalog/CatalogDiff.vue','frontend/src/components/catalog/CatalogDiff.spec.ts','README.md','docs/接口文档.md','docs/空间目录HTTP使用说明.md','docs/空间目录使用与部署说明.md']]
files += [root/p for p in ['frontend/src/api/catalog.ts','frontend/src/components/catalog/CatalogBatchRows.vue','frontend/src/components/catalog/CatalogBatchRows.spec.ts']]
files += [*root.joinpath('test-data/reference/catalog/C08').iterdir()]
# 补充本轮清空夹具来源/校验，避免重生成已经验收的XLSX或覆盖历史字节。
provenance=root/'test-data/reference/catalog/C08/来源与校验.md';clear=root/'test-data/reference/catalog/C08/c08-clear.json'
if 'c08-clear.json' not in provenance.read_text(encoding='utf-8'):
 provenance.write_text(provenance.read_text(encoding='utf-8')+'\nc08-clear.json 为同一合成目标的最小三态更新，只提供catalogKey与comment:null，其余字段省略保留。字节数 '+str(clear.stat().st_size)+'，SHA256 `'+hashlib.sha256(clear.read_bytes()).hexdigest()+'`。\n',encoding='utf-8')
for p in files:
 if p.suffix not in ('.xlsx',):p.write_text(p.read_text(encoding='utf-8-sig').replace('\r\n','\n').replace('\r','\n'),encoding='utf-8',newline='\n')
from sys import path
path.insert(0,str(root/'verification/C08/scripts'))
from run_command import sources
snapshot=sources();(root/'verification/C08/最终冻结源码.json').write_text(json.dumps(snapshot,ensure_ascii=False,indent=2),encoding='utf-8')
(root/'verification/C08/源码白名单.json').write_text(json.dumps({p.relative_to(root).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in files},ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True);print('FROZEN',len(snapshot),'mapped files;',len(files),'whitelist; UTF-8/LF; no dependency/lock change',flush=True)
