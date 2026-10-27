async page => {
  await page.goto('http://127.0.0.1:5188');await page.getByRole('tab',{name:'目录管理',exact:true}).click();await page.getByRole('button',{name:'新建导入',exact:true}).click();await page.getByRole('combobox',{name:'导入目录类型',exact:true}).selectOption('TARGET');await page.getByRole('combobox',{name:'文件格式',exact:true}).selectOption('JSON');await page.getByLabel('选择目录文件',{exact:true}).setInputFiles('test-data/reference/catalog/C08/c08-clear.json');await page.getByRole('button',{name:'上传并解析',exact:true}).click();await page.getByRole('button',{name:'查看第1行差异',exact:true}).click();
  const dialog=page.getByRole('dialog',{name:'导入行字段差异',exact:true});
  const states=await dialog.locator('tbody tr').evaluateAll(rows=>Object.fromEntries(rows.map(row=>[row.querySelector('th')?.textContent?.trim(),row.querySelector('.catalog-state')?.textContent?.trim()])));
  for(const label of ['id','名称','半长轴（米）'])if(states[label]!=='保留')throw new Error(label+'缺键误标:'+states[label]);
  await page.screenshot({path:'output/playwright/c08-diff-fixed-retained.png',fullPage:true,animations:'disabled'});
  const cleared=dialog.getByRole('cell',{name:'将清空',exact:true});await cleared.scrollIntoViewIfNeeded();await page.screenshot({path:'output/playwright/c08-diff-fixed-cleared.png',fullPage:true,animations:'disabled'});
  return {missingKeysRemain:true,explicitNullCleared:true,states};
}
