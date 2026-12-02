import { validateStandardPayload } from './standardPayload'

/**
 * 弹道相机功能角色编码与界面展示名称映射。键必须与后端 OrbitCalculator.CameraRole 枚举名逐字一致，
 * 阶段约束结果中的 cameraRole 字段即按这些编码返回。
 */
export const CAMERA_ROLE_LABELS = {
  SURVEILLANCE_GUIDANCE: '监视引导',
  FINE_TRACKING: '精跟',
}

/**
 * 飞行阶段编码与界面中文名称映射。键必须与后端 OrbitCalculator.FlightPhase 枚举名逐字一致；
 * 弹道目标使用 BOOST/MIDCOURSE/REENTRY，高超目标使用 BOOST/PRE_GLIDE/GLIDE/POST_GLIDE/REENTRY。
 */
export const FLIGHT_PHASE_LABELS = {
  BOOST: '助推段',
  MIDCOURSE: '关机后自由段',
  PRE_GLIDE: '滑翔前过渡段',
  GLIDE: '滑翔段',
  POST_GLIDE: '滑翔后间隔段',
  REENTRY: '再入段',
}

/**
 * 将后端返回的相机角色与载荷大类格式化为可读标签。
 * @param {string} [cameraRole] 阶段结果中的相机角色编码；原始结果没有该字段，传空时返回空串
 * @param {string} [payloadType] 弹道载荷大类编码 GROUND（对地）或 SPACE（对空）
 * @returns {string} 对地载荷为“对地监视引导/对地精跟”，对空载荷按业务叫法为“对空监视/对空精跟”；
 *   未知大类只返回角色名；未知角色编码原样回显，不猜测含义
 */
export function formatCameraRoleLabel(cameraRole, payloadType = '') {
  if (!cameraRole) return ''
  const roleText = CAMERA_ROLE_LABELS[cameraRole] || cameraRole
  if (payloadType === 'GROUND') return `对地${roleText}`
  if (payloadType === 'SPACE') return cameraRole === 'SURVEILLANCE_GUIDANCE' ? '对空监视' : `对空${roleText}`
  return roleText
}

/**
 * 将弧段覆盖的飞行阶段编码数组格式化为中文摘要。
 * @param {string[]} [flightPhases] 弧段按采样出现顺序去重后的阶段编码；原始结果没有该字段
 * @returns {string} 形如“助推段 → 关机后自由段 → 再入段”；空数组或非数组返回空串，未知编码原样回显
 */
export function formatFlightPhasesLabel(flightPhases) {
  if (!Array.isArray(flightPhases) || !flightPhases.length) return ''
  return flightPhases.map((phase) => FLIGHT_PHASE_LABELS[phase] || phase).join(' → ')
}

/**
 * 提交前校验 ballistics[i] 的目标阶段与最低海拔高度字段，规则与后端 TargetPhaseConfig 一致：
 * - 六个字段全部缺省视为不启用阶段约束，返回空数组；只要出现任一字段，targetType 就必须是 BALLISTIC 或 HYPERSONIC；
 * - 秒数（boostDurationSec/glideStartSec/glideEndSec/reentryStartSec，单位秒）须为非负有限数；
 *   minimumAltitudeM（单位米）须为有限数，允许零与负值；
 * - 弹道目标不得携带滑翔字段，且再入开始不早于助推结束（允许相等）；
 * - 高超目标必须给出滑翔起止，且满足 助推结束 <= 滑翔开始 < 滑翔结束 <= 再入开始。
 * 目标类型非法时只返回这一条错误：类型决定其余字段如何解释，继续校验没有意义。
 * @param {object} target 单个目标的请求字段
 * @returns {string[]} 中文错误文案列表，不含目标名前缀
 */
export function validateTargetPhaseInput(target) {
  const hasAny =
    Boolean(target.targetType) ||
    target.boostDurationSec !== undefined ||
    target.glideStartSec !== undefined ||
    target.glideEndSec !== undefined ||
    target.reentryStartSec !== undefined ||
    target.minimumAltitudeM !== undefined
  if (!hasAny) return []
  const errors = []
  if (target.targetType !== 'BALLISTIC' && target.targetType !== 'HYPERSONIC') {
    errors.push('目标类型必须为弹道或高超')
    return errors
  }
  const finiteNonNeg = (n) => typeof n === 'number' && Number.isFinite(n) && n >= 0
  if (!finiteNonNeg(target.boostDurationSec)) errors.push('助推时长必须为非负有限秒数')
  if (!finiteNonNeg(target.reentryStartSec)) errors.push('再入开始时刻必须为非负有限秒数')
  if (typeof target.minimumAltitudeM !== 'number' || !Number.isFinite(target.minimumAltitudeM))
    errors.push('最低海拔高度必须为有限数值（米）')
  if (target.targetType === 'HYPERSONIC') {
    if (!finiteNonNeg(target.glideStartSec)) errors.push('滑翔开始时刻必须为非负有限秒数')
    if (!finiteNonNeg(target.glideEndSec)) errors.push('滑翔结束时刻必须为非负有限秒数')
    if (
      finiteNonNeg(target.boostDurationSec) &&
      finiteNonNeg(target.glideStartSec) &&
      target.glideStartSec < target.boostDurationSec
    )
      errors.push('滑翔开始不得早于助推结束')
    if (
      finiteNonNeg(target.glideStartSec) &&
      finiteNonNeg(target.glideEndSec) &&
      target.glideEndSec <= target.glideStartSec
    )
      errors.push('滑翔结束须晚于滑翔开始')
    if (
      finiteNonNeg(target.glideEndSec) &&
      finiteNonNeg(target.reentryStartSec) &&
      target.reentryStartSec < target.glideEndSec
    )
      errors.push('再入开始不得早于滑翔结束')
  } else {
    if (target.glideStartSec !== undefined || target.glideEndSec !== undefined)
      errors.push('弹道目标不支持滑翔段参数')
    if (
      finiteNonNeg(target.boostDurationSec) &&
      finiteNonNeg(target.reentryStartSec) &&
      target.reentryStartSec < target.boostDurationSec
    )
      errors.push('再入开始不得早于助推结束')
  }
  return errors
}

/** 目录只有身份，不静默填入根数；用户必须编辑或显式采用已标注非生产的原基准。 */
export function emptySatelliteOrbit() {
  return {
    semiMajorAxisM: null,
    eccentricity: null,
    inclinationDeg: null,
    raanDeg: null,
    argumentOfPerigeeDeg: null,
    meanAnomalyDeg: null,
    epochUtc: '',
  }
}
/** 原回归基准，由按钮明确采用；绝非该目录卫星真实根数。 */
export function applyReferenceOrbit() {
  return {
    semiMajorAxisM: 7530612,
    eccentricity: 0.00085,
    inclinationDeg: 64.8,
    raanDeg: 120,
    argumentOfPerigeeDeg: 270,
    meanAnomalyDeg: 30,
    epochUtc: '2026/07/01 10:00:00.000',
  }
}
/** 原服务支持 HTTP/HTTPS/MinIO；仅导入远程地址，不把浏览器本机路径交给服务器。 */
export function isRemoteBallisticSource(value) {
  return /^(https?:\/\/[^\s]+|minio:\/\/[^\s]+)$/i.test(value.trim())
}
/** 字面UTC校验：只用UTC构造核对日历，不转换/格式化输入，不受Asia/Shanghai影响。 */
export function isValidLiteralUtc(value) {
  if (!value.trim()) return true
  const match = /^(\d{4})[/-](\d{2})[/-](\d{2}) (\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,3}))?$/.exec(value.trim())
  if (!match) return false
  const [year, month, day, hour, minute, second] = match.slice(1, 7).map(Number)
  const date = new Date(Date.UTC(year, month - 1, day, hour, minute, second))
  return (
    date.getUTCFullYear() === year &&
    date.getUTCMonth() + 1 === month &&
    date.getUTCDate() === day &&
    date.getUTCHours() === hour &&
    date.getUTCMinutes() === minute &&
    date.getUTCSeconds() === second
  )
}
/** 提交边界沿T20：有限根数与近地点、原正步长/正次数、long安全整数、标准载荷及可选阶段参数定位。 */
export function validateWindowRequest(value, uploadedServerPaths = new Set(), targetDraftErrors = []) {
  const errors = []
  for (const [label, number] of [
    ['偏移起点', value.startOffsetSec],
    ['偏移步长', value.stepSizeSec],
    ['计算次数', value.numCalculations],
  ]) {
    if (!Number.isSafeInteger(number)) errors.push(`${label}必须为浏览器可精确表示的安全整数`)
  }
  if (value.stepSizeSec <= 0) errors.push('偏移步长必须大于0秒')
  if (value.numCalculations <= 0) errors.push('计算次数必须大于0')
  if ([value.startOffsetSec, value.stepSizeSec, value.numCalculations].every(Number.isSafeInteger)) {
    const last = BigInt(value.startOffsetSec) + BigInt(value.stepSizeSec) * (BigInt(value.numCalculations) - 1n)
    if (last > BigInt(Number.MAX_SAFE_INTEGER) || last < BigInt(Number.MIN_SAFE_INTEGER))
      errors.push('末次偏移超过浏览器安全整数范围')
  }
  if (!Number.isFinite(value.targetSampleStepSec)) errors.push('目标采样步长必须为有限数（秒，<=0自动）')
  if (value.trajectoryPointOutput !== 0 && value.trajectoryPointOutput !== 1) errors.push('轨迹点输出必须为0或1')
  if (!['TWO_BODY', 'J2_SECULAR', 'J2_NUMERICAL'].includes(value.orbitModel)) errors.push('轨道模型无效')
  if (!value.ballistics.length) errors.push('请至少添加一个弹道目标')
  for (const target of value.ballistics) {
    if (!target.csvPath.trim()) errors.push(`目标${target.targetName}：请成功上传文件或导入网络地址`)
    else if (
      !isRemoteBallisticSource(target.csvPath) &&
      !uploadedServerPaths.has(target.csvPath) &&
      /^(?:[A-Za-z]:|\\|file:)/i.test(target.csvPath)
    )
      errors.push(`目标${target.targetName}：不能使用浏览器本机路径，请上传或导入网络地址`)
    if (!isValidLiteralUtc(target.baseLaunchUTC || ''))
      errors.push(`目标${target.targetName}：基准发射UTC格式或日期无效`)
    for (const phaseErr of validateTargetPhaseInput(target))
      errors.push(`目标${target.targetName}：${phaseErr}`)
  }
  for (const draftError of targetDraftErrors) {
    if (draftError && !errors.includes(draftError)) errors.push(draftError)
  }
  if (!value.satellites.length) errors.push('请至少配置一颗卫星')
  for (const satellite of value.satellites) {
    const numeric = [
      'semiMajorAxisM',
      'eccentricity',
      'inclinationDeg',
      'raanDeg',
      'argumentOfPerigeeDeg',
      'meanAnomalyDeg',
    ]
    for (const field of numeric)
      if (satellite[field] === null || !Number.isFinite(satellite[field]))
        errors.push(`卫星${satellite.name}：${field}须明确填写有限根数`)
    const a = satellite.semiMajorAxisM
    const e = satellite.eccentricity
    if (a !== null && a <= 0) errors.push(`卫星${satellite.name}：半长轴必须大于0米`)
    if (e !== null && (e < 0 || e >= 1)) errors.push(`卫星${satellite.name}：偏心率必须满足0≤e<1`)
    if (a !== null && e !== null && a * (1 - e) <= 6371008.8)
      errors.push(`卫星${satellite.name}：近地点半径不能落入地球内部`)
    if (!isValidLiteralUtc(satellite.epochUtc)) errors.push(`卫星${satellite.name}：历元UTC格式或日期无效`)
    if (!satellite.payloads.length) errors.push(`卫星${satellite.name}：至少配置一个标准载荷，禁止旧载荷回退`)
    for (const payload of satellite.payloads) {
      errors.push(
        ...validateStandardPayload(payload).map(
          (error) => `卫星${satellite.name}/载荷${payload.payloadName}：${error}`,
        ),
      )
      if (
        payload.cameraRole != null &&
        payload.cameraRole !== '' &&
        payload.cameraRole !== 'SURVEILLANCE_GUIDANCE' &&
        payload.cameraRole !== 'FINE_TRACKING'
      ) {
        errors.push(`卫星${satellite.name}/载荷${payload.payloadName}：相机角色必须为监视引导或精跟`)
      }
    }
  }
  return errors
}
