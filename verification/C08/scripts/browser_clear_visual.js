async (page) => {
  await page.goto('http://127.0.0.1:5188');
  // 重跑时准备不同的持久化备注，避免相同值编辑被页面正确阻止后误判为超时。
  const prepared=await page.evaluate(async()=>{const base='/api/v1/space/catalog';const caps=await(await fetch(base+'/capabilities')).json();if(caps.identityMode!=='DEMO_ANONYMOUS')throw new Error('仅限demo');const path=base+'/items/targets/C08-TARGET';const old=await(await fetch(path)).json();return (await fetch(path,{method:'PUT',headers:{'Content-Type':'application/json'},body:JSON.stringify({patch:{comment:null},expectedRowVersion:old.rowVersion,reason:'C08只为最终差异截图准备原始备注的可逆前置状态',allowWarnings:false})})).status;});if(prepared!==200)throw new Error('截图前置状态失败');
  await page.getByRole('tab',{name:'目录管理',exact:true}).click();
  await page.getByRole('button',{name:'目标目录',exact:true}).click();await page.getByRole('textbox',{name:'目录关键词',exact:true}).fill('C08-TARGET');await page.getByRole('button',{name:'查询',exact:true}).click();
  await page.getByRole('button',{name:'查看详情',exact:true}).click();await page.getByRole('button',{name:'编辑对象',exact:true}).click();
  await page.getByRole('textbox',{name:'备注',exact:true}).fill('C08浏览器将清空原始备注');await page.getByRole('textbox',{name:'对象变更原因',exact:true}).fill('C08真实浏览器准备清空差异并核对持久化原值');await page.getByRole('button',{name:'保存更改',exact:true}).click();await page.getByRole('button',{name:'编辑对象',exact:true}).waitFor();
  await page.getByRole('button',{name:'Close this dialog',exact:true}).click();await page.getByRole('button',{name:'新建导入',exact:true}).click();
  await page.getByRole('combobox',{name:'导入目录类型',exact:true}).selectOption('TARGET');await page.getByRole('combobox',{name:'文件格式',exact:true}).selectOption('JSON');
  const downloads=[];
  for(const label of ['下载CSV模板','下载Excel模板']) {const wait=page.waitForEvent('download');await page.getByRole('button',{name:label,exact:true}).click();const d=await wait;await d.saveAs('verification/runtime/C08/'+d.suggestedFilename());downloads.push(d.suggestedFilename());}
  await page.getByLabel('选择目录文件',{exact:true}).setInputFiles('test-data/reference/catalog/C08/c08-clear.json');await page.getByRole('button',{name:'上传并解析',exact:true}).click();
  await page.getByRole('button',{name:'查看第1行差异',exact:true}).click();const diff=page.getByRole('dialog',{name:'导入行字段差异',exact:true});await diff.getByRole('cell',{name:'将清空',exact:true}).waitFor();await diff.getByRole('cell',{name:'C08浏览器将清空原始备注',exact:true}).waitFor();await page.screenshot({path:'output/playwright/c08-clear-diff.png',fullPage:true,animations:'disabled'});await page.getByRole('button',{name:'Close this dialog',exact:true}).click();
  return {clearOriginalVisible:true,animationsDisabledForVisualCapture:true};
}
