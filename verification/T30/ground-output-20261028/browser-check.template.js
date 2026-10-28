async (page) => {
  // 本项仅验证用户a.json在真实页面的展示/下载，不将拦截响应计作后端物理计算证据。
  const root = 'G:/5-YG/space-ground-visible';
  // 执行前由Python以JSON字符串注入本机a.json；模板不保存用户的运行结果。
  const raw = __RESPONSE_TEXT__;
  const result = JSON.parse(raw);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  await page.route('**/api/v1/ballistic/files', route => route.fulfill({
    status: 201, contentType: 'application/json', body: JSON.stringify({
      fileId: 'ground-contract', originalName: 'ground-contract.csv',
      serverPath: 'server/ground-contract.csv', sizeBytes: 100, contentType: 'text/csv',
    }),
  }));
  await page.route('**/api/v1/ballistic/files/ground-contract/preview*', route => route.fulfill({
    status: 200, contentType: 'application/json', body: JSON.stringify({
      header: ['UTC'], rows: [['2026/07/01 07:57:00.000']], totalRows: 1, page: 1, limit: 50, metadata: {},
    }),
  }));
  await page.route('**/api/orbit/visibility/search', route => route.fulfill({
    status: 200, contentType: 'application/json', body: raw,
  }));
  await page.getByRole('button', { name: '使用示例弹道', exact: true }).click();
  await page.getByText('ground-contract.csv', { exact: true }).first().waitFor();
  await page.getByRole('button', { name: '计算可见窗口', exact: true }).click();
  await page.locator('[data-test=payload-group-select]').waitFor();
  const observed = [];
  for (const group of result.payloadResults) {
    await page.locator('[data-test=payload-group-select]').click();
    await page.getByRole('option', { name: group.payloadType, exact: true }).click();
    const summary = await page.locator('[data-test=best-summary]').innerText();
    for (const value of [group.best.visibleArcCount, group.best.visibleDurationSec, group.best.offsetSecond]) {
      if (!summary.includes(String(value))) throw new Error('本组最优摘要不匹配：' + group.payloadType);
    }
    const offsets = await page.locator('[data-test=offset-select]').innerText();
    if (!offsets.includes(group.best.offsetSecond + ' 秒')) throw new Error('未定位本组最优偏移');
    observed.push({ payloadType: group.payloadType, summary, offsets });
  }
  await page.getByText('计算记录与导出', { exact: true }).click();
  const downloadEvent = page.waitForEvent('download');
  await page.getByRole('button', { name: '下载原始响应 JSON', exact: true }).click();
  const stream = await (await downloadEvent).createReadStream();
  let downloaded = '';
  for await (const chunk of stream) downloaded += chunk.toString('utf8');
  if (raw !== downloaded) throw new Error('下载字节与a.json不一致');
  if (errors.length) throw new Error('页面异常：' + errors.join(';'));
  await page.screenshot({ path: root + '/output/playwright/ground-output-20261028.png', fullPage: true });
  const evidence = {
    purpose: '用户a.json的浏览器合同回放，后端计算另由真实HTTP测试覆盖',
    groups: observed, downloadBytesExact: true, pageErrors: errors,
    sourceSha256: __SOURCE_SHA256__,
  };
  return evidence;
}
