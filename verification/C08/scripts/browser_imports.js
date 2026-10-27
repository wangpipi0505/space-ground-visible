async (page) => {
  // 真实Vue控件上传四格式；每一步都等待可见状态和实际HTTP确认，不用API代替向导。
  await page.goto('http://127.0.0.1:5188');
  await page.getByRole('tab', {name:'目录管理',exact:true}).click();
  const results=[];
  // CSV/JSON已在前轮独立成功提交；继续尚未提交的格式，失败历史保留。
  for (const [kind,format,file] of [['STATION','EXCEL','c08-station.xlsx'],['SATELLITE','TLE','c08-satellite-three.tle']]) {
    await page.getByRole('button',{name:'新建导入',exact:true}).click();
    await page.getByRole('combobox',{name:'导入目录类型',exact:true}).selectOption(kind);
    await page.getByRole('combobox',{name:'文件格式',exact:true}).selectOption(format);
    await page.getByRole('textbox',{name:'导入来源说明',exact:true}).fill('C08隔离合成夹具真实浏览器四格式验收');
    await page.getByLabel('选择目录文件',{exact:true}).setInputFiles('test-data/reference/catalog/C08/'+file);
    const uploaded=page.waitForResponse(r=>r.request().method()==='POST'&&r.url().endsWith('/catalog/imports'));
    await page.getByRole('button',{name:'上传并解析',exact:true}).click();
    const response=await uploaded; if(response.status()!==202)throw new Error('upload '+await response.text());
    const first=await response.json();
    await page.getByRole('button',{name:'下一步',exact:true}).waitFor();
    await page.getByRole('button',{name:'下一步',exact:true}).click();
    const checked=await page.evaluate(async id=>await (await fetch('/api/v1/space/catalog/imports/'+id)).json(),first.batchId);
    if(checked.status!=='VALIDATED'||checked.errorRows)throw new Error('fixture校验失败:'+JSON.stringify(checked));
    await page.getByRole('button',{name:'下一步',exact:true}).click();
    await page.getByRole('textbox',{name:'导入变更原因',exact:true}).fill('C08真实四格式浏览器核对变更后确认目录导入');
    await page.getByRole('textbox',{name:'导入确认文字',exact:true}).fill('确认导入');
    await page.getByRole('checkbox',{name:'我已核对新增/更新/删除数量与将清空字段',exact:true}).check();
    const warn=page.getByRole('checkbox',{name:'我已逐项阅读并明确认可 WARN 警告',exact:true});
    if(await warn.isVisible()) {
      const rows=await page.evaluate(async id=>await (await fetch('/api/v1/space/catalog/imports/'+id+'/rows')).json(),first.batchId);
      const codes=rows.records.flatMap(row=>row.errors.map(error=>error.code));
      if(format!=='TLE'||codes.some(code=>code!=='TIME_PRECISION_NORMALIZED'))throw new Error('成功fixture出现非预期警告:'+JSON.stringify(codes));
      if(!await page.getByRole('button',{name:'提交导入',exact:true}).isDisabled())throw new Error('WARN未确认已可提交');
      await page.screenshot({path:'output/playwright/c08-tle-warn-blocked.png',fullPage:true});
      await warn.check();
    }
    const committed=page.waitForResponse(r=>r.request().method()==='POST'&&r.url().endsWith('/'+first.batchId+'/commit'));
    await page.getByRole('button',{name:'提交导入',exact:true}).click();
    const result=await committed; if(result.status()!==200)throw new Error('commit '+await result.text());
    results.push({file,uploadStatus:response.status(),batch:await result.json()});
    await page.getByText('导入已提交，目录版本',{exact:false}).waitFor();
    await page.screenshot({path:'output/playwright/c08-'+format.toLowerCase()+'-committed.png',fullPage:true});
    await page.getByRole('button',{name:'关闭向导',exact:true}).click();
  }
  return results;
}
