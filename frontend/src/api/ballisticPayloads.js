import { ballisticAuxBaseUrl, checkBallisticResponse } from './ballisticHttp'
/** 调用 T20 辅助校验/回显，不持久化且不启动窗口计算；HTTP 400 保留中文后端错误。 */
export async function previewBallisticPayload(payload) {
  const response = await fetch(`${ballisticAuxBaseUrl}/payloads/preview`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  })
  await checkBallisticResponse(response, '载荷预览')
  // 与空间 typed client 相同，在 HTTP 边界按明确后端契约读取，不扩展旧计算响应。
  return await response.json()
}

/**
 * 预览完整保持 payloadId/payloadName 与十字段的 null/0/-1；身份不进入共用编辑器。
 * @typedef {Object} BallisticPayloadDefinition
 * 继承字段：StandardPayloadRequest。
 * @property {string} payloadId
 * @property {string} payloadName
 * @property {'SURVEILLANCE_GUIDANCE' | 'FINE_TRACKING'} [cameraRole]
 *   可选相机细分角色（监视引导/精跟），只参与弹道目标飞行阶段的可见性判定，不改变载荷十字段的几何约束；
 *   缺省时后端按监视引导兼容。空间目标载荷没有该字段。
 */
