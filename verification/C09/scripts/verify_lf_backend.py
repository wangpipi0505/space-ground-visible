"""C09 Java 8 隔离验证驱动：真实 backend 工作目录、独立构建、原始双流与源码摘要。"""
from pathlib import Path
import datetime, hashlib, json, os, shutil, subprocess, sys, tempfile, xml.etree.ElementTree as ET
ROOT=Path(__file__).resolve().parents[3]; EV=ROOT/'verification/C09'; BACK=ROOT/'backend'
def sha(p): return hashlib.sha256(p.read_bytes()).hexdigest()
def sources():
    return {p.relative_to(ROOT).as_posix():sha(p) for p in sorted([*BACK.joinpath('src').rglob('*'),BACK/'pom.xml']) if p.is_file()}
def run(label, goals):
    infofile=EV/'lf-final-build-location.json'
    if not infofile.exists():
        temp=Path(tempfile.mkdtemp(prefix='space-c09-lf-final-java8-')); pom=temp/'pom.xml'
        text=(BACK/'pom.xml').read_text('utf-8')
        build=f'''<directory>{temp.as_posix()}/build</directory><sourceDirectory>{BACK.as_posix()}/src/main/java</sourceDirectory><testSourceDirectory>{BACK.as_posix()}/src/test/java</testSourceDirectory><resources><resource><directory>{BACK.as_posix()}/src/main/resources</directory></resource></resources><testResources><testResource><directory>{BACK.as_posix()}/src/test/resources</directory></testResource></testResources>'''
        text=text.replace('<build>','<build>'+build).replace('<plugins>','<plugins><plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId><configuration><workingDirectory>'+BACK.as_posix()+'</workingDirectory></configuration></plugin>',1)
        pom.write_text(text,encoding='utf-8'); infofile.write_text(json.dumps(dict(pom=str(pom),build=str(temp/'build'),pomSha256=sha(pom)),indent=2),encoding='utf-8')
    info=json.loads(infofile.read_text('utf-8')); before=sources(); start=datetime.datetime.now(datetime.timezone.utc)
    argv=[shutil.which('mvn.cmd'),'-f',info['pom'],*goals]; env=dict(os.environ,JAVA_HOME='C:/Program Files/Eclipse Adoptium/jdk-8.0.472.8-hotspot'); env['PATH']=env['JAVA_HOME']+'/bin'+os.pathsep+env['PATH']
    with (EV/(label+'-stdout.bin')).open('wb') as out,(EV/(label+'-stderr.bin')).open('wb') as err: result=subprocess.run(argv,cwd=BACK,env=env,stdout=out,stderr=err)
    end=datetime.datetime.now(datetime.timezone.utc); reports=[]; counts=dict(tests=0,failures=0,errors=0,skipped=0)
    dest=EV/(label+'-surefire'); dest.mkdir(exist_ok=True)
    for p in sorted(Path(info['build']).joinpath('surefire-reports').glob('TEST-*.xml')):
        if p.stat().st_mtime >= start.timestamp():
            shutil.copy2(p,dest/p.name); node=ET.parse(p).getroot()
            for key in counts: counts[key]+=int(node.attrib.get(key,0))
            reports.append(dict(file=str((dest/p.name).relative_to(ROOT)),sha256=sha(p),skipped=[dict(testcase=t.attrib,details=[x.attrib for x in t.findall('skipped')]) for t in node.findall('testcase') if t.find('skipped') is not None]))
    after=sources(); meta=dict(actualArgv=argv,cwd=str(BACK),javaHome=env['JAVA_HOME'],startUtc=start.isoformat(),endUtc=end.isoformat(),exitCode=result.returncode,sourcesBefore=before,sourcesAfter=after,sourcesUnchanged=before==after,pom=info,counts=counts,windowReports=reports)
    (EV/(label+'-command.json')).write_text(json.dumps(meta,ensure_ascii=False,indent=2),encoding='utf-8'); print(json.dumps(dict(label=label,exitCode=result.returncode,counts=counts),ensure_ascii=False)); return result.returncode
if __name__=='__main__': sys.exit(run(sys.argv[1],sys.argv[2:]))
