/** 两业务共用典型默认值；方向约束按“视场锥/姿态范围”二选一，不再把两种规则同时叠加。 */
export function createDefaultPayload(payloadType = 'SPACE') {
  const cone = payloadType === 'GROUND'
  return {
    payloadType,
    pointingMode: cone ? 'FOV_CONE' : 'ATTITUDE_WINDOW',
    minDistanceKm: 1000,
    maxDistanceKm: 4000,
    azimuthMinDeg: cone ? null : 90,
    azimuthMaxDeg: cone ? null : 270,
    elevationMinDeg: cone ? null : -4,
    elevationMaxDeg: cone ? null : 60,
    angleRateDegPerSec: cone ? 1 : 0.3,
    sunAvoidHalfAngleDeg: cone ? 45 : 90,
    startupAngleRateDegPerSec: cone ? null : 0.07,
    // 对地默认视场锥半角沿用原合同监视口径57.5°；姿态范围模式不携带视场锥半角。
    fovHalfAngleDeg: cone ? 57.5 : null,
  }
}
/** 白名单提取十二个标准字段，移除身份、历史米/锥角/只读标志；不归一化 0/-1 sentinel。 */
export function standardPayloadFields(value) {
  return {
    payloadType: value.payloadType,
    pointingMode: value.pointingMode ?? null,
    minDistanceKm: value.minDistanceKm ?? null,
    maxDistanceKm: value.maxDistanceKm ?? null,
    azimuthMinDeg: value.azimuthMinDeg ?? null,
    azimuthMaxDeg: value.azimuthMaxDeg ?? null,
    elevationMinDeg: value.elevationMinDeg ?? null,
    elevationMaxDeg: value.elevationMaxDeg ?? null,
    angleRateDegPerSec: value.angleRateDegPerSec ?? null,
    sunAvoidHalfAngleDeg: value.sunAvoidHalfAngleDeg ?? null,
    startupAngleRateDegPerSec: value.startupAngleRateDegPerSec ?? null,
    fovHalfAngleDeg: value.fovHalfAngleDeg ?? null,
  }
}
/** 按标准载荷接口规则返回中文问题列表；方向约束只校验所选模式对应的参数。 */
export function validateStandardPayload(value) {
  const errors = []
  const fields = standardPayloadFields(value)
  const finite = (number) => typeof number === 'number' && Number.isFinite(number)
  if (fields.payloadType !== 'SPACE' && fields.payloadType !== 'GROUND') errors.push('载荷类型必须为对空或对地')
  if (fields.pointingMode !== 'FOV_CONE' && fields.pointingMode !== 'ATTITUDE_WINDOW')
    errors.push('请选择指向约束模式：视场锥或姿态范围')
  for (const [label, number] of [
    ['距离下限', fields.minDistanceKm],
    ['距离上限', fields.maxDistanceKm],
  ]) {
    if (!finite(number) || number < 0 || number > Number.MAX_VALUE / 1000)
      errors.push(`${label}必须为可换算为米的非负有限数（公里）`)
  }
  if (
    finite(fields.minDistanceKm) &&
    finite(fields.maxDistanceKm) &&
    fields.maxDistanceKm !== 0 &&
    fields.maxDistanceKm <= fields.minDistanceKm
  ) {
    errors.push('距离上限为 0 时不限，否则必须大于距离下限')
  }
  // 先判断成对空值，再判断有限与窗口范围；不能依赖数字控件的 min/max 或 JSON 归一化。
  const checkWindow = (label, min, max, lower, upper) => {
    if (min === null && max === null) return
    if (min === null || max === null) {
      errors.push(`${label}上下限必须同时填写或同时留空`)
      return
    }
    if (!finite(min) || !finite(max) || min < lower || max > upper || min >= max)
      errors.push(`${label}必须为有限数且满足 ${lower} ≤ 下限 < 上限 ≤ ${upper}（度）`)
  }
  if (fields.pointingMode === 'ATTITUDE_WINDOW') {
    checkWindow('方位角', fields.azimuthMinDeg, fields.azimuthMaxDeg, 0, 360)
    checkWindow('俯仰角', fields.elevationMinDeg, fields.elevationMaxDeg, fields.payloadType === 'GROUND' ? -91 : -90, 90)
    if (fields.fovHalfAngleDeg !== null) errors.push('姿态范围模式不能同时填写视场锥半角')
  } else if (fields.pointingMode === 'FOV_CONE') {
    if (!finite(fields.fovHalfAngleDeg) || fields.fovHalfAngleDeg <= 0 || fields.fovHalfAngleDeg > 180)
      errors.push('视场锥半角必须为大于 0 且不超过 180 的有限数（度）')
    if ([fields.azimuthMinDeg, fields.azimuthMaxDeg, fields.elevationMinDeg, fields.elevationMaxDeg].some((v) => v !== null))
      errors.push('视场锥模式不能同时填写方位/俯仰姿态范围')
  }
  if (
    !finite(fields.angleRateDegPerSec) ||
    (fields.angleRateDegPerSec < 0 && !(fields.payloadType === 'SPACE' && fields.angleRateDegPerSec === -1))
  ) {
    errors.push(
      fields.payloadType === 'SPACE'
        ? '对空最大视线跟踪角速度必须为非负有限数或 -1；0/-1 表示不限'
        : '对地最大视线跟踪角速度必须为非负有限数；0 为真实零上限，不能使用 -1',
    )
  }
  if (!finite(fields.sunAvoidHalfAngleDeg) || fields.sunAvoidHalfAngleDeg < 0 || fields.sunAvoidHalfAngleDeg > 180)
    errors.push('太阳回避半角必须为 0..180 的有限数（度）')
  if (
    fields.startupAngleRateDegPerSec !== null &&
    (!finite(fields.startupAngleRateDegPerSec) ||
      (fields.startupAngleRateDegPerSec < 0 && fields.startupAngleRateDegPerSec !== -1))
  )
    errors.push('启动角速度必须留空、-1 或非负有限数（度/秒）')
  return errors
}

/**
 * 十二个标准业务字段；历史 profile 响应可缺失字段，空控件显式使用 null。身份由业务包装保留。
 * @typedef {Object} StandardPayloadConfiguration
 * @property {PayloadType} payloadType
 * @property {'FOV_CONE' | 'ATTITUDE_WINDOW' | null} pointingMode 方向约束模式：视场锥或姿态范围，二选一。
 * @property {number | null} [minDistanceKm] 公里；下限非负，上限 0 不限，其他上限必须大于下限。
 * @property {number | null} [maxDistanceKm]
 * @property {number | null} [azimuthMinDeg] 姿态范围模式的LVLH方位度；双 null 不限，0 ≤ 下限 < 上限 ≤ 360。
 * @property {number | null} [azimuthMaxDeg]
 * @property {number | null} [elevationMinDeg] 姿态范围模式的LVLH俯仰度；正向背地球，GROUND 下限 -91，双 null 不限。
 * @property {number | null} [elevationMaxDeg]
 * @property {number | null} [angleRateDegPerSec] 度/秒；SPACE 0/-1 不限，GROUND 0 是真实零上限且不允许 -1。
 * @property {number | null} [sunAvoidHalfAngleDeg] 度；0..180，0 关闭太阳回避。
 * @property {number | null} [startupAngleRateDegPerSec] 度/秒；null/-1 禁用，其余非负有限；当前仅元数据，不参与计算。
 * @property {number | null} fovHalfAngleDeg 度；仅视场锥模式使用的视场锥半角，必填 0 < 半角 ≤ 180，180 等效全空间。
 */

/** 提交结构必须明确包含十二字段；缺失值变为 null 以触发必填或成对校验，不推测为零。
 * @typedef {Required<StandardPayloadConfiguration>} StandardPayloadRequest
 */
