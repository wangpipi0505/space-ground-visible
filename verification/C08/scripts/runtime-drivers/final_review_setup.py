from pathlib import Path
import tempfile,json,xml.etree.ElementTree as ET
root=Path.cwd();runtime=Path(tempfile.mkdtemp(prefix='space-c08-final-review-'));ns='{http://maven.apache.org/POM/4.0.0}'
tree=ET.parse(root/'backend/pom.xml');ET.register_namespace('',ns[1:-1]);p=tree.getroot();build=p.find(ns+'build')
for name,value in [('sourceDirectory',root/'backend/src/main/java'),('testSourceDirectory',root/'backend/src/test/java'),('directory',runtime/'build')]:ET.SubElement(build,ns+name).text=value.as_posix()
for name,child,src in [('resources','resource','main'),('testResources','testResource','test')]:
    r=ET.SubElement(ET.SubElement(build,ns+name),ns+child);ET.SubElement(r,ns+'directory').text=(root/f'backend/src/{src}/resources').as_posix()
    if src=='main':
        exc=ET.SubElement(r,ns+'excludes')
        for pattern in ['static/**','application-local*','application-private*']:ET.SubElement(exc,ns+'exclude').text=pattern
plugins=build.find(ns+'plugins');plugin=ET.SubElement(plugins,ns+'plugin');ET.SubElement(plugin,ns+'groupId').text='org.apache.maven.plugins';ET.SubElement(plugin,ns+'artifactId').text='maven-surefire-plugin'
config=ET.SubElement(plugin,ns+'configuration');ET.SubElement(config,ns+'workingDirectory').text=(root/'backend').as_posix();ET.SubElement(config,ns+'argLine').text='-Dfile.encoding=UTF-8'
pom=runtime/'pom.xml';tree.write(pom,encoding='UTF-8',xml_declaration=True)
info=dict(runRoot=str(runtime),pom=str(pom),build=str(runtime/'build'))
(root/'verification/runtime/C08/final-review-runtime.json').write_text(json.dumps(info,indent=2),encoding='utf-8');print(json.dumps(info))
