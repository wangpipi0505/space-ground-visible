from pathlib import Path
import subprocess,json,hashlib,sys
root=Path.cwd();ev=root/'verification/C08';sys.path.insert(0,str(ev/'scripts'))
from run_command import sources
baseline=json.loads((ev/'final-review-fix-baseline.json').read_text(encoding='utf-8'))
for name,info in baseline['fixtures'].items():
    p=root/'test-data/reference/catalog/C08'/name
    assert p.stat().st_size==info['bytes'] and hashlib.sha256(p.read_bytes()).hexdigest()==info['sha256']
subprocess.run([sys.executable,'-X','utf8','-B',str(ev/'scripts/runtime-drivers/freeze.py'),'--check-fixtures-only'],check=True)
javafiles=['backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogWriteService.java','backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/parser/XlsxCatalogReader.java','backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogPayloadWriteTest.java','backend/src/test/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogResourceBoundaryTest.java']
cp='C:/Users/Administrator/.m2/repository/com/google/googlejavaformat/google-java-format/1.7/google-java-format-1.7.jar;C:/Users/Administrator/.m2/repository/com/google/errorprone/javac-shaded/9+181-r4173-1/javac-shaded-9+181-r4173-1.jar;C:/Users/Administrator/.m2/repository/com/google/guava/guava/32.1.3-jre/guava-32.1.3-jre.jar'
subprocess.run(['C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot/bin/java.exe','-cp',cp,'com.google.googlejavaformat.java.Main','--aosp','--replace',*[str(root/p) for p in javafiles]],check=True)
current=sources();old=json.loads((ev/'final-review-fix-before-最终冻结源码.json').read_text(encoding='utf-8'))
changed=[p for p in current if old.get(p)!=current[p]]
assert len(changed)==9,changed
white=json.loads((ev/'final-review-fix-before-源码白名单.json').read_text(encoding='utf-8'))
white={key:current[key] for key in dict.fromkeys([*white,*changed])}
(ev/'最终冻结源码.json').write_text(json.dumps(current,ensure_ascii=False,indent=2),encoding='utf-8')
(ev/'源码白名单.json').write_text(json.dumps(white,ensure_ascii=False,indent=2),encoding='utf-8')
finger=lambda v:hashlib.sha256(json.dumps(v,ensure_ascii=False,sort_keys=True,separators=(',',':')).encode()).hexdigest()
result=dict(sourceFingerprint=finger(current),backendFingerprint=finger({k:v for k,v in current.items() if k.startswith('backend/')}),frontendFingerprint=finger({k:v for k,v in current.items() if k.startswith('frontend/')}),sourceCount=len(current),whitelistCount=len(white),changedSourceKeys=changed,fixturesUnchanged=True)
(ev/'final-review-frozen.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8')
subprocess.run(['git','diff','--check'],check=True);print(json.dumps(result,ensure_ascii=False))
