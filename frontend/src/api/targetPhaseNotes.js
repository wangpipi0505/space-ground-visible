import { ballisticAuxBaseUrl, checkBallisticResponse } from './ballisticHttp'

/** 校验和下载共用单目标注记输入，错误响应先交给已有的中文 HTTP 错误处理。 */
async function postNotes(action, input, signal) {
  const response = await fetch(`${ballisticAuxBaseUrl}/phase-notes/${action}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: JSON.stringify(input),
    signal,
  })
  await checkBallisticResponse(response, '阶段注记')
  // 静态站点可能在接口未部署时返回 200 和首页 HTML，不能把它保存为 JSON。
  if (!/^application\/json(?:\s*;|$)/i.test(response.headers.get('Content-Type') || '')) {
    throw new Error('阶段注记服务未返回 JSON，请检查接口地址或部署版本。')
  }
  return response
}

/** 提交当前目标的注记，返回服务端补齐 UTC 的报告对象；卡片切换时可通过 signal 取消。 */
export async function validateTargetPhaseNotes(input, signal) {
  const response = await postNotes('validate', input, signal)
  return response.json()
}

/** 读取后端附件的原始字节，交由发起请求的卡片决定是否保存下载。 */
export async function exportTargetPhaseNotes(input, signal) {
  const response = await postNotes('export', input, signal)
  return response.blob()
}
