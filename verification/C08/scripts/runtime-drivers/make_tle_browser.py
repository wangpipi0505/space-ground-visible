from pathlib import Path
p=Path('verification/C08/scripts/browser_planning.js')
s=p.read_text(encoding='utf-8').replace('C08合成观测星','C08合成TLE观测星').replace("s.catalogKey==='C08-SAT'","s.catalogKey==='SAT-99981'").replace('sat.semiMajorAxis!==7078137',"sat.modelType!=='TLE_SGP4'").replace('c08-planning-succeeded.png','c08-tle-planning-succeeded.png').replace('c08-history-detail.png','c08-tle-history-detail.png')
Path('verification/C08/scripts/browser_tle_planning.js').write_text(s,encoding='utf-8')
