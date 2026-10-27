"""I01文案修正先备份当前交付，建立独立合同测试POM，禁止覆盖539原报告目录。"""
from pathlib import Path
import hashlib,json,shutil,subprocess,tempfile,xml.etree.ElementTree as ET
root=Path.cwd();ev=root/'verification/C08';sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
for name in ['最终冻结源码.json','源码白名单.json','实现报告.md','最终验证摘要.json','最终运行交接.json','证据白名单.json','运行驱动源码摘要.json','audit-final-drivers.json','证据核验.json','根代理运行产物核验.json']:
    dest=ev/('contract-fix-before-'+name);assert not dest.exists();shutil.copyfile(ev/name,dest)
shutil.copyfile(root/'docs/openapi/openapi.json',ev/'contract-fix-before-openapi.json')
index=Path(subprocess.check_output(['git','rev-parse','--git-path','index'],text=True).strip()).resolve()
baseline=dict(indexPath=str(index),indexSha256=sha(index),rootEvidenceSha256=sha(ev/'证据核验.json'),rootRuntimeEvidenceSha256=sha(ev/'根代理运行产物核验.json'),strongestReviewSha256=sha(ev/'最终全分支审查报告.md'),runtimeMetadataSha256=sha(ev/'package-runtime-audit-final.json'))
(ev/'contract-fix-baseline.json').write_text(json.dumps(baseline,ensure_ascii=False,indent=2),encoding='utf-8')
runtime=Path(tempfile.mkdtemp(prefix='space-c08-contract-'));ns='{http://maven.apache.org/POM/4.0.0}';ET.register_namespace('',ns[1:-1]);tree=ET.parse(root/'backend/pom.xml');build=tree.getroot().find(ns+'build')
for name,value in [('sourceDirectory',root/'backend/src/main/java'),('testSourceDirectory',root/'backend/src/test/java'),('directory',runtime/'build')]:ET.SubElement(build,ns+name).text=value.as_posix()
for name,child,src in [('resources','resource','main'),('testResources','testResource','test')]:
    r=ET.SubElement(ET.SubElement(build,ns+name),ns+child);ET.SubElement(r,ns+'directory').text=(root/f'backend/src/{src}/resources').as_posix()
    if src=='main':
        ex=ET.SubElement(r,ns+'excludes')
        for pattern in ['static/**','application-local*','application-private*']:ET.SubElement(ex,ns+'exclude').text=pattern
plugin=ET.SubElement(build.find(ns+'plugins'),ns+'plugin');ET.SubElement(plugin,ns+'groupId').text='org.apache.maven.plugins';ET.SubElement(plugin,ns+'artifactId').text='maven-surefire-plugin';config=ET.SubElement(plugin,ns+'configuration');ET.SubElement(config,ns+'workingDirectory').text=(root/'backend').as_posix();ET.SubElement(config,ns+'argLine').text='-Dfile.encoding=UTF-8'
pom=runtime/'pom.xml';tree.write(pom,encoding='UTF-8',xml_declaration=True)
info=dict(runRoot=str(runtime),pom=str(pom),build=str(runtime/'build'),surefireWorkingDirectory=str(root/'backend'),pomSha256=sha(pom))
(root/'verification/runtime/C08/contract-runtime.json').write_text(json.dumps(info,ensure_ascii=False,indent=2),encoding='utf-8');print(json.dumps(info,ensure_ascii=False))
