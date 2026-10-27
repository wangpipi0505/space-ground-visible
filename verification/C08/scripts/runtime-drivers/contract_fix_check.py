"""I01专用文案/结构核验：只替换18个description字符串，逐路由对照真实同步/异步边界。"""
from pathlib import Path
import copy,datetime,hashlib,json,re,sys,xml.etree.ElementTree as ET,zipfile
root=Path.cwd();ev=root/'verification/C08';base='/api/v1/space/catalog';read=lambda p:json.loads(p.read_text(encoding='utf-8'));sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
descriptions={
 ('post','/imports','413'):'上传原始流实际字节超过20MiB或容器multipart限额时同步返回413。解析ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等资源失败不属于上传直接413：可先返回202，随后批次查询HTTP200且status=VALIDATION_FAILED，详见issues。',
 ('get','/imports','413'):'同步JSON响应数值资源超限时可返回413/NUMBER_LIMIT。本路由查询批次历史，不接收文件，上传大小或解析行数不是本路由的直接413条件。',
 ('get','/imports/template','413'):'保留统一413资源错误响应声明。本路由生成模板，不接收或解析上传文件，无上传文件大小或解析行数的直接413条件。',
 ('get','/imports/{batchId}','413'):'同步JSON响应数值资源超限时可返回413/NUMBER_LIMIT。异步ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT解析失败以批次status=VALIDATION_FAILED和issues呈现；正常批次查询仍为HTTP200，不将该批次失败改成HTTP413。',
 ('get','/imports/{batchId}/rows','413'):'历史raw/normalized/before/after等同步JSON输出数值资源超限时返回413/NUMBER_LIMIT。本路由只分页读取预览，不上传文件；异步解析资源失败以批次VALIDATION_FAILED呈现，不是文件大小或行数导致本路由直接413。',
 ('get','/imports/{batchId}/errors.csv','413'):'保留统一413资源错误响应声明。本路由下载批次错误CSV，不接收文件，也不重新解析原文件，无上传文件大小或解析行数的直接413条件。',
 ('post','/imports/{batchId}/validate','413'):'本路由不上传文件。异步重解析/校验的ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等失败由批次VALIDATION_FAILED承载（接收202、批次查询200），不是重校验请求直接HTTP413；同步JSON响应数值资源超限时可返回413/NUMBER_LIMIT。',
 ('post','/imports/{batchId}/commit','413'):'同步提交请求JSON数值资源超限时返回413/NUMBER_LIMIT。本路由不接收文件、不重新解析原文件；文件大小或解析行数不是直接413条件，应先核对原异步批次状态与issues。',
 ('post','/imports/{batchId}/rollback','413'):'同步回滚请求JSON数值资源超限时返回413/NUMBER_LIMIT。本路由不接收或重新解析上传文件，上传大小或解析行数不是本路由的直接413条件。',
 ('get','/items/{catalogType}','413'):'目录对象（包括历史载荷）同步JSON输出数值资源超限时返回413/NUMBER_LIMIT。本路由只查询目录，不接收文件，上传大小或解析行数不是直接413条件。',
 ('get','/items/{catalogType}/{catalogKey}','413'):'对象详情（包括历史载荷）同步JSON输出数值资源超限时返回413/NUMBER_LIMIT。本路由不接收文件，上传大小或解析行数不是直接413条件。',
 ('put','/items/{catalogType}/{catalogKey}','413'):'同步补丁JSON入站数值或对象响应出站数值超出安全资源预算时返回413/NUMBER_LIMIT。本路由不上传或解析文件，文件大小或解析行数不是直接413条件。',
 ('delete','/items/{catalogType}/{catalogKey}','413'):'同步删除请求JSON或所返回对象的历史数值资源超限时返回413/NUMBER_LIMIT。本路由不接收文件，上传大小或解析行数不是直接413条件。',
 ('post','/items/{catalogType}/{catalogKey}/restore','413'):'同步恢复请求JSON或所返回对象的历史数值资源超限时返回413/NUMBER_LIMIT。本路由不接收文件，上传大小或解析行数不是直接413条件。',
 ('get','/changes','413'):'审计before/after等历史JSON输出的数值资源超限时返回413/NUMBER_LIMIT。本路由不接收文件，上传大小或解析行数不是直接413条件。',
 ('post','/imports','202'):'文件已可靠保存并调度异步处理；202不保证解析及行数/字段/数值资源校验通过，也不固定仍在PARSING。ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等失败随后以批次status=VALIDATION_FAILED和issues呈现，GET批次仍返回HTTP200。',
 ('post','/imports/{batchId}/validate','202'):'请求已受理；已排队或运行时返回原状态，不重复调度。需要重校验时异步执行，202不保证资源解析通过。ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等失败随后以批次status=VALIDATION_FAILED和issues呈现，GET批次仍返回HTTP200。',
 ('get','/imports/{batchId}','200'):'成功读取批次，包括status=VALIDATION_FAILED的失败批次。HTTP200仅表示查询成功，不代表文件已校验通过；异步ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等问题见issues。'
}
path=root/'docs/openapi/openapi.json';before=(ev/'contract-fix-before-openapi.json').read_bytes();old=json.loads(before.decode('utf-8'));text=path.read_bytes().decode('utf-8')
if '--apply' in sys.argv:
    assert path.read_bytes()==before
    replacements=[]
    for (verb,suffix,status),description in descriptions.items():
        route=base+suffix;routeStart=text.index('    '+json.dumps(route)+': {');methodStart=text.index('      '+json.dumps(verb)+': {',routeStart);responseStart=text.index('          '+json.dumps(status)+': {',methodStart)
        previous=old['paths'][route][verb]['responses'][status]['description'];literal=json.dumps(previous,ensure_ascii=False);start=text.index('"description": '+literal,responseStart)+len('"description": ')
        replacements.append((start,start+len(literal),json.dumps(description,ensure_ascii=False)))
    assert len({start for start,end,value in replacements})==18
    for start,end,value in sorted(replacements,reverse=True):text=text[:start]+value+text[end:]
    path.write_bytes(text.encode('utf-8'))
if '--adjust-revalidate' in sys.argv:
    previous=json.loads(text)['paths'][base+'/imports/{batchId}/validate']['post']['responses']['202']['description']
    assert previous=='已调度已有原文件的异步重解析/校验；202不保证资源解析通过。ROW_LIMIT/FIELD_LIMIT/NUMBER_LIMIT等失败随后以批次status=VALIDATION_FAILED和issues呈现，GET批次仍返回HTTP200。'
    text=text.replace(json.dumps(previous,ensure_ascii=False),json.dumps(descriptions[('post','/imports/{batchId}/validate','202')],ensure_ascii=False),1);path.write_bytes(text.encode('utf-8'))
current=read(path);left=copy.deepcopy(old);right=copy.deepcopy(current);changed=[]
for key,description in descriptions.items():
    verb,suffix,status=key;route=base+suffix;a=left['paths'][route][verb]['responses'][status];b=right['paths'][route][verb]['responses'][status]
    assert b['description']==description;assert a['description']!=b['description'];changed.append(dict(method=verb.upper(),path=route,status=status,before=a['description'],after=b['description']))
    a['description']=b['description']='DESCRIPTION_ONLY'
assert left==right,'description以外的schema/状态/参数/路径等结构改变'
catalog413=[(v,p) for p,methods in current['paths'].items() if p.startswith(base+'/') for v,op in methods.items() if isinstance(op,dict) and '413' in op.get('responses',{})];assert len(catalog413)==15
assert path.read_bytes().count(b'\n')==before.count(b'\n') and path.read_bytes().count(b'\r')==before.count(b'\r') and path.read_bytes().startswith(b'\xef\xbb\xbf')==before.startswith(b'\xef\xbb\xbf')
controller=root/'backend/src/main/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogController.java';source=controller.read_text(encoding='utf-8')
assert source.count('MultipartFile file')==1 and '@PostMapping(value = "/imports", consumes = "multipart/form-data")' in source
for method in ['history','batch','rows','items','item','changes','validate','commit','rollback','edit','delete','restore']:
    start=source.index('public JsonNode '+method+'(');methodText=source[start:source.index('\n    }',start)];assert 'exact(' in methodText
for method in ['template','errors']:
    start=source.index('public void '+method+'(');methodText=source[start:source.index('\n    }',start)];assert 'exact(' not in methodText and 'MultipartFile' not in methodText
numeric=root/'backend/src/main/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogJson.java';numericText=numeric.read_text(encoding='utf-8');assert 'CatalogFileParser.checkNumber(value)' in numericText and 'CatalogFileParser.checkNumberToken(parser.getText())' in numericText
revalidation=root/'backend/src/main/java/com/runisys/orbit/spacevisibility/application/space/catalog/CatalogImportService.java';assert 'if (scheduled.contains(batchId)) return batch;' in revalidation.read_text(encoding='utf-8')
http=root/'backend/src/test/java/com/runisys/orbit/spacevisibility/api/space/catalog/CatalogHttpTest.java';httpText=http.read_text(encoding='utf-8')
for excerpt in ['void extremeNumericResourcesFailSafelyWithoutCatalogOrAuditWrites()', '.andExpect(status().isPayloadTooLarge())', '.andExpect(jsonPath("$.code").value("NUMBER_LIMIT"))', '.andExpect(status().isAccepted())', '.andExpect(status().isOk())', 'isEqualTo("VALIDATION_FAILED")', 'new byte[20 * 1024 * 1024 + 1]']:assert excerpt in httpText
prior=read(ev/'contract-fix-before-最终验证摘要.json');reports=prior['onlyCommandWindowReports'];assert len(reports)==104 and all(sha(Path(p['file']))==p['sha256'] for p in reports)
httpReport=next(p for p in reports if p['file'].endswith('CatalogHttpTest.xml'));xml=ET.parse(httpReport['file']).getroot();case=next(c for c in xml.findall('testcase') if c.get('name')=='extremeNumericResourcesFailSafelyWithoutCatalogOrAuditWrites');assert not any(case.find(tag) is not None for tag in ['failure','error','skipped'])
package=read(ev/'package-runtime-audit-final.json');assert sha(Path(package['jarPath']))==package['jarSha256']
with zipfile.ZipFile(package['jarPath']) as jar:assert not any(n.endswith('openapi.json') for n in jar.namelist())
assert {p.relative_to(Path(package['frontendRoot'])).as_posix():sha(p) for p in Path(package['frontendRoot']).rglob('*') if p.is_file()}==package['frontendManifest']
result=dict(utc=datetime.datetime.now(datetime.timezone.utc).isoformat(),scope='文案/结构轻量检查；只读对照既有HTTP断言及audit-final539历史XML，未重跑HTTP/全套/包/浏览器',changedDescriptionCount=18,catalog413Count=15,descriptions=changed,nonDescriptionStructureUnchanged=True,lineCountBomAndLineEndingsUnchanged=True,controllerSha256=sha(controller),numericBoundarySha256=sha(numeric),historicalHttpAssertions=dict(source=str(http),sha256=sha(http),priorCommand='audit-final-java8-full-command.json',passedCase=case.get('name'),reportSha256=httpReport['sha256']),old104SurefireReportsUnchanged=True,jarSha256=package['jarSha256'],jarDoesNotBundleStaticOpenApi=True,frontendManifestUnchanged=True,expectedBackendPid=64696,expectedGatewayPid=54384)
(ev/'contract-fix-check.json').write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');print('PASS 15 route-specific413 +2 asynchronous202 +batch200; only18 description lines changed; code/oldHTTP assertions/104XML/JAR/static bindings checked')
