from pathlib import Path
import json,zipfile,html,hashlib
root=Path.cwd(); dest=root/'test-data/reference/catalog/C08';dest.mkdir(parents=True,exist_ok=True)
sat={'catalogKey':'C08-SAT','name':'C08合成观测星','modelType':'KEPLER_6','epochTime':'2026-07-01T10:00:00Z','semiMajorAxisKm':'7078.137','eccentricity':'0','inclinationDeg':'50','raanDeg':'30','argPeriapsisDeg':'0','meanAnomalyDeg':'0','comment':''}
(dest/'c08-satellite.csv').write_text('\ufeff'+','.join(sat)+'\n'+','.join('"'+str(v).replace('"','""')+'"' for v in sat.values())+'\n',encoding='utf-8')
target=dict(sat,catalogKey='C08-TARGET',name='C08合成目标星',semiMajorAxisKm='7278.137',meanAnomalyDeg='30',belong='US',comment=None);target.pop('country',None)
(dest/'c08-target.json').write_text(json.dumps(dict(schemaVersion='1.0',catalogType='TARGET',items=[target]),ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
station={'catalogKey':'C08-STATION','name':'C08合成地面站','longitudeDeg':'100','latitudeDeg':'30','heightM':'0','minElevationDeg':'0','maxElevationDeg':'90'}
def xlsx(path,obj):
 with zipfile.ZipFile(path,'w',zipfile.ZIP_DEFLATED) as z:
  z.writestr('[Content_Types].xml','<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>')
  z.writestr('_rels/.rels','<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>')
  z.writestr('xl/workbook.xml','<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="C08" sheetId="1" r:id="rId1"/></sheets></workbook>')
  z.writestr('xl/_rels/workbook.xml.rels','<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>')
  rows=''
  for no,vals in enumerate([obj.keys(),obj.values()],1):
   rows+='<row r="'+str(no)+'">'+''.join('<c r="'+chr(65+i)+str(no)+'" t="inlineStr"><is><t>'+html.escape(v)+'</t></is></c>' for i,v in enumerate(vals))+'</row>'
  z.writestr('xl/worksheets/sheet1.xml','<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>'+rows+'</sheetData></worksheet>')
xlsx(dest/'c08-station.xlsx',station)
l1='1 54699U 22169A   26222.92719756 -.00000049  00000-0  34238-4 0  9991';l2='2 54699  59.9959  59.5305 0002059 300.6111  59.4721 14.29555684191183'
def line(s):
 s=s[:2]+'99981'+s[7:68];return s+str(sum(int(c) if c.isdigit() else 1 if c=='-' else 0 for c in s)%10)
tle=line(l1)+'\n'+line(l2)+'\n'
(dest/'c08-satellite-three.tle').write_text('C08合成TLE观测星\n'+tle,encoding='utf-8');(dest/'c08-satellite-two.tle').write_text(tle,encoding='utf-8')
manifest={p.name:dict(bytes=p.stat().st_size,sha256=hashlib.sha256(p.read_bytes()).hexdigest()) for p in dest.iterdir() if p.is_file() and p.suffix!='.md'}
(dest/'来源与校验.md').write_text('# C08合成目录验收夹具\n\n全部为非生产合成数据。KEPLER和站点参数取既有DemoDataInitializer合成圆轨道/站点规则，目标相位30度。TLE轨道两行来自既有CatalogFileParserTest的54699样例，仅将NORAD改为99981并重算模10校验位，名称加C08前缀；仅测试格式，不代表真实卫星。XLSX由标准库生成最小OOXML真实ZIP工作簿，CSV含UTF-8 BOM、全字段引号和空comment，JSON明确null且省略country。\n\n```json\n'+json.dumps(manifest,ensure_ascii=False,indent=2)+'\n```\n',encoding='utf-8')
print(json.dumps(manifest))
