from pathlib import Path
import subprocess,json,time,urllib.request,sys
root=Path.cwd();meta=json.loads((root/'verification/runtime/C08/capacity-process.json').read_text());run=Path(meta['runRoot']);pid=meta['pid']
observed=json.loads(subprocess.check_output(['powershell.exe','-NoProfile','-Command',f'Get-CimInstance Win32_Process -Filter "ProcessId={pid}" | Select-Object ProcessId,CommandLine | ConvertTo-Json'],encoding='utf-8'))
assert '--server.port=18089' in observed['CommandLine'] and run.as_posix() in observed['CommandLine'];print('verified owned',pid,flush=True)
subprocess.run(['powershell.exe','-NoProfile','-Command',f'Stop-Process -Id {pid}'],check=True);time.sleep(2)
sql="""INSERT INTO ZG_XZ_MANAGE_TARGET (ID_,CATALOG_KEY_,NAME_,MODEL_TYPE_,EPOCH_TIME_,A_,E_,I_,M_,RAAN_,ARG_PER_,BELONG_,WEIGHT_,ROW_VERSION_,SOURCE_) SELECT 1000000+N, 'C08-SEED-'||N, 'C08-seed-'||N,'KEPLER_6',TIMESTAMP '2026-07-01 10:00:00',7278137,0,50,30,30,0,'US',120,1,'C08_CONTROLLED_SEED' FROM SYSTEM_RANGE(20000,99998) R(N);
INSERT INTO ZG_CATALOG_CHANGE_LOG (CATALOG_TYPE_,CATALOG_KEY_,ACTION_,OPERATOR_ID_,OPERATOR_NAME_,REASON_,CREATED_AT_) SELECT 'TARGET','C08-SEED-'||N,'CREATE','C08_SEED','C08 controlled seed','C08 isolated capacity fixture',CURRENT_TIMESTAMP FROM SYSTEM_RANGE(20000,99999) R(N);
SELECT COUNT(*) AS TARGET_TOTAL FROM ZG_XZ_MANAGE_TARGET;
SELECT COUNT(*) AS AUDIT_TOTAL FROM ZG_CATALOG_CHANGE_LOG;"""
if '--all-seed' in sys.argv:
 sql=sql.replace('SYSTEM_RANGE(20000,99998)','SYSTEM_RANGE(0,99998)').replace('SYSTEM_RANGE(20000,99999)','SYSTEM_RANGE(0,99999)')+" UPDATE ZG_CATALOG_STATE SET VERSION_=1 WHERE CATALOG_TYPE_='TARGET';"
if '--probe-index' in sys.argv:
 sql="EXPLAIN SELECT ID_,CATALOG_KEY_ FROM ZG_XZ_MANAGE_TARGET WHERE DELETED_=0 ORDER BY CATALOG_KEY_ LIMIT 50 OFFSET 50000; CREATE INDEX IDX_C08_TARGET_ACTIVE_KEY ON ZG_XZ_MANAGE_TARGET(DELETED_,CATALOG_KEY_); EXPLAIN SELECT ID_,CATALOG_KEY_ FROM ZG_XZ_MANAGE_TARGET WHERE DELETED_=0 ORDER BY CATALOG_KEY_ LIMIT 50 OFFSET 50000; SELECT COUNT(*) FROM ZG_XZ_MANAGE_TARGET;"
if '--drop-redundant' in sys.argv:
 sql="DROP INDEX IDX_CAT_TGT_DELETED; EXPLAIN SELECT ID_,CATALOG_KEY_ FROM ZG_XZ_MANAGE_TARGET WHERE DELETED_=0 ORDER BY CATALOG_KEY_ LIMIT 50 OFFSET 50000; SELECT COUNT(*) FROM ZG_XZ_MANAGE_TARGET; SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_='TARGET';"
if '--restore-original-index' in sys.argv:
 sql="CREATE INDEX IDX_CAT_TGT_DELETED ON ZG_XZ_MANAGE_TARGET(DELETED_); SELECT COUNT(*) FROM ZG_XZ_MANAGE_TARGET; SELECT VERSION_ FROM ZG_CATALOG_STATE WHERE CATALOG_TYPE_='TARGET';"
(run/'seed.sql').write_text(sql,encoding='utf-8')
args=[meta['argv'][0],'-cp','C:/Users/Administrator/.m2/repository/com/h2database/h2/1.4.200/h2-1.4.200.jar','org.h2.tools.Shell','-url','jdbc:h2:file:'+run.as_posix()+'/db;MODE=MySQL;DATABASE_TO_LOWER=TRUE','-user','sa','-password','','-sql',sql]
result=subprocess.run(args,stdout=subprocess.PIPE,stderr=subprocess.PIPE);print(result.stdout.decode(errors='replace'));print(result.stderr.decode(errors='replace'));assert result.returncode==0
assert b'Error:' not in result.stdout and b'100000' in result.stdout
p=subprocess.Popen(meta['argv'],cwd=meta['cwd'],stdout=(run/'restarted-stdout.log').open('wb'),stderr=(run/'restarted-stderr.log').open('wb'),creationflags=subprocess.CREATE_NO_WINDOW);meta['pid']=p.pid
(root/'verification/runtime/C08/capacity-process.json').write_text(json.dumps(meta,indent=2));print('restarted',p.pid,flush=True)
for i in range(60):
 try:
  print(urllib.request.urlopen('http://127.0.0.1:18089/api/v1/space/health').read().decode());break
 except Exception:time.sleep(1)
