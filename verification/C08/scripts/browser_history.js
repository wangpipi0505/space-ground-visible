async page => {
  await page.goto('http://127.0.0.1:5188');await page.getByRole('tab',{name:'任务结果记录',exact:true}).click();
  // 通过服务端SUCCEEDED且包含C08目标的真实历史记录取得原任务ID；不查当前目录代替快照。
  const record=await page.evaluate(async()=>{const d=await(await fetch('/api/v1/space/visibility/task-results/2114864694660472834')).json();if(d.status==='SUCCEEDED'&&d.catalogSnapshotJson?.includes('C08-TARGET'))return d;throw new Error('C08原始成功记录未找到');});
  await page.getByPlaceholder('按任务标识或备注搜索').fill(record.taskId);await page.locator('[data-test="query-task-results"]').click();const response=page.waitForResponse(r=>r.url().endsWith('/visibility/task-results/'+record.id));await page.getByRole('row').filter({hasText:record.taskId}).locator('[data-test="open-task-result-detail"]').click();const result=await response;if(result.status()!==200)throw new Error('精确历史ID未命中');await page.getByText('目录输入已冻结',{exact:true}).waitFor();
  const status=await page.locator('[data-test="task-result-snapshot-status"]').innerText();if(!status.includes('schema 1')||!status.includes('SATELLITE: 3')||!status.includes('TARGET: 1'))throw new Error(status);
  await page.locator('.task-result-detail .el-loading-mask').waitFor({state:'hidden'});
  await page.screenshot({path:'output/playwright/c08-history-frozen-after-restart.png',fullPage:true,animations:'disabled'});return {id:record.id,url:result.url(),status,detail:await result.json()};
}
