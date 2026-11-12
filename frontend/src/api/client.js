const configuredBaseUrl = import.meta.env.VITE_API_BASE_URL?.trim()
const apiBaseUrl = (configuredBaseUrl || '/api/v1/space').replace(/\/$/, '')
/** 空间HTTP失败的真实状态与中文业务说明；调用方据status区分409未就绪、404未知和服务异常。 */
export class ApiRequestError extends Error {
  status
  constructor(status, message) {
    super(message)
    this.status = status
  }
}
/**
 * 向空间目标服务发起 GET 请求，并将 JSON 响应转换为调用方声明的类型。
 */
export async function getApi(path) {
  return requestApi(path, { method: 'GET' })
}
/**
 * 向空间目标服务发起 JSON POST 请求，统一设置内容类型并序列化请求体。
 */
export async function postApi(path, payload) {
  return requestApi(path, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
}

/** 独立空间窗口展示解析后的 JSON，下载保留同一次成功响应的原始 UTF-8 字节。 */
export async function searchSpaceWindows(payload) {
  return requestApi('/visibility/search', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  }, true)
}
/**
 * 向空间目标服务发起 JSON PUT 请求，用于更新卫星等长期基础配置。
 *
 * @param path 相对于空间目标服务根路径的接口地址
 * @param payload 需要序列化的请求体
 * @returns 后端返回的业务响应
 */
export async function putApi(path, payload) {
  return requestApi(path, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
}
/**
 * 向空间目标服务发起 DELETE 请求，用于取消异步规划任务等可撤销操作。
 *
 * @param path 相对于空间目标服务根路径的接口地址
 * @returns 后端返回的业务响应
 */
export async function deleteApi(path) {
  return requestApi(path, { method: 'DELETE' })
}
/**
 * 执行实际 HTTP 调用；非成功响应转换为包含状态码和业务错误信息的 ApiRequestError。
 */
async function requestApi(path, options, preserveBytes = false) {
  const response = await fetch(`${apiBaseUrl}${path}`, options)
  if (preserveBytes && response.ok) {
    const rawBytes = await response.arrayBuffer()
    return { response: JSON.parse(new TextDecoder('utf-8').decode(rawBytes)), rawBytes }
  }
  const responseText = await response.text()
  const body = responseText ? parseResponse(responseText) : null
  if (!response.ok) {
    const message = isErrorResponse(body) ? body.error : `请求失败（HTTP ${response.status}）`
    throw new ApiRequestError(response.status, message)
  }
  return body
}
/**
 * 优先按 JSON 解析响应正文；非 JSON 文本原样返回，便于显示网关或服务异常内容。
 */
function parseResponse(responseText) {
  try {
    return JSON.parse(responseText)
  } catch {
    return responseText
  }
}
/**
 * 判断响应对象是否符合后端统一异常结构，避免不安全的属性访问。
 */
function isErrorResponse(value) {
  return typeof value === 'object' && value !== null && 'error' in value && typeof value.error === 'string'
}
