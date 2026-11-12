import { isValidLiteralUtc } from './ballisticWindow'
import { standardPayloadFields, validateStandardPayload } from './standardPayload'

/** 六根数使用与弹道页面相同的字段名、米及度。CSV 仅在浏览器转换为这些请求字段。 */
export const spaceOrbitFields = [
  ['semiMajorAxisM', '半长轴 (m)'], ['eccentricity', '偏心率'], ['inclinationDeg', '倾角 (°)'],
  ['raanDeg', '升交点赤经 (°)'], ['argumentOfPerigeeDeg', '近地点幅角 (°)'], ['meanAnomalyDeg', '平近点角 (°)'],
]
const csvColumns = ['name', ...spaceOrbitFields.map(([field]) => field), 'epochUtc']
export const SPACE_ORBIT_CSV_HEADER = csvColumns.join(',')

export function emptySpaceOrbit(modelType = 'KEPLER_6') {
  return modelType === 'TLE_SGP4'
    ? { modelType, line1: '', line2: '' }
    : { modelType, ...Object.fromEntries(spaceOrbitFields.map(([field]) => [field, null])), epochUtc: '' }
}

/** TLE 前 68 列数字取原值，减号计 1，其余计 0。第 69 列保存和的个位。 */
function validTleChecksum(line) {
  let sum = 0
  for (const char of line.slice(0, 68)) {
    if (char >= '0' && char <= '9') sum += Number(char)
    else if (char === '-') sum++
  }
  return String(sum % 10) === line[68]
}

/** 校验单位、有效数值和 UTC 字面量。TLE 的完整格式由现有空间传播器校验。 */
export function validateSpaceOrbit(orbit) {
  if (orbit.modelType === 'TLE_SGP4') {
    if (!/^1 .{67}$/.test(orbit.line1) || !/^2 .{67}$/.test(orbit.line2) ||
      orbit.line1.slice(2, 7) !== orbit.line2.slice(2, 7)) throw new Error('TLE 须提供同一编号的完整两行根数')
    if (!validTleChecksum(orbit.line1) || !validTleChecksum(orbit.line2)) throw new Error('TLE 校验位无效')
    return { modelType: 'TLE_SGP4', line1: orbit.line1, line2: orbit.line2 }
  }
  if (orbit.modelType !== 'KEPLER_6') throw new Error('轨道类型无效')
  for (const [field, label] of spaceOrbitFields) {
    if (!Number.isFinite(orbit[field])) throw new Error(`${label}须为有限数值`)
  }
  if (orbit.semiMajorAxisM <= 0) throw new Error('半长轴必须大于 0 米')
  if (orbit.eccentricity < 0 || orbit.eccentricity >= 1) throw new Error('偏心率须在 [0,1) 范围内')
  const epochUtc = orbit.epochUtc.trim()
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,3})?Z$/.test(epochUtc) ||
    !isValidLiteralUtc(epochUtc.slice(0, -1).replace('T', ' '))) throw new Error('历元须为有效的 ISO UTC 时间')
  return { modelType: 'KEPLER_6', ...Object.fromEntries(spaceOrbitFields.map(([field]) => [field, orbit[field]])), epochUtc }
}

/** 单行 CSV 字段，支持带逗号的名称和双引号转义；轨道记录不接受跨行字段。 */
function csvFields(line) {
  const result = []
  let cursor = 0
  for (const match of line.matchAll(/(?:^|,)(?:"((?:[^"]|"")*)"|([^",]*))(?=,|$)/g)) {
    if (match.index !== cursor) throw new Error('CSV 引号格式无效')
    cursor += match[0].length
    result.push((match[1] == null ? match[2] : match[1].replace(/""/g, '"')).trim())
  }
  if (cursor !== line.length) throw new Error('CSV 引号格式无效')
  return result
}

/** 先完整解析整个文件，再由页面一次性加入有效记录，避免半批导入。 */
export function parseSpaceOrbitFile(filename, text) {
  const lines = text.replace(/^\uFEFF/, '').split(/\r?\n/).map((line) => line.trim()).filter(Boolean)
  if (filename.toLowerCase().endsWith('.csv')) {
    if (!lines.length || csvFields(lines[0]).join(',') !== SPACE_ORBIT_CSV_HEADER) {
      throw new Error('CSV 表头须与六根数模板一致')
    }
    if (lines.length < 2) throw new Error('CSV 至少须包含一条轨道记录')
    return lines.slice(1).map((line, index) => {
      try {
        const fields = csvFields(line)
        if (fields.length !== csvColumns.length || !fields[0]) throw new Error('名称或列数无效')
        const orbit = Object.fromEntries(spaceOrbitFields.map(([field], n) => [field, fields[n + 1] === '' ? null : Number(fields[n + 1])]))
        return { name: fields[0], orbit: validateSpaceOrbit({ modelType: 'KEPLER_6', ...orbit, epochUtc: fields[fields.length - 1] }) }
      } catch (failure) {
        throw new Error(`CSV 记录 ${index + 1}：${failure.message}`)
      }
    })
  }
  if (!/\.(tle|txt)$/i.test(filename)) throw new Error('请选择六根数 CSV 或 TLE 文本文件')
  const records = []
  for (let index = 0; index < lines.length;) {
    const title = lines[index].startsWith('1 ') ? '' : lines[index++].replace(/^0\s+/, '')
    const line1 = lines[index++] || ''
    const line2 = lines[index++] || ''
    try {
      records.push({ name: title || `TLE ${line1.slice(2, 7).trim()}`, orbit: validateSpaceOrbit({ modelType: 'TLE_SGP4', line1, line2 }) })
    } catch (failure) {
      throw new Error(`TLE 第 ${records.length + 1} 组：${failure.message}`)
    }
  }
  if (!records.length) throw new Error('TLE 文件至少须包含一组两行根数')
  return records
}

/** 目录对象只提交主键，手工和文件使用完全相同的内联轨道合同。 */
export function spaceOrbitRequestEntry(entry, observer) {
  const key = observer ? 'satelliteId' : 'targetId'
  const value = entry.catalogId != null ? { catalogId: entry.catalogId } : {
    [key]: entry[key], name: entry.name.trim(), orbit: validateSpaceOrbit(entry.orbit),
  }
  if (entry.catalogId == null && !value.name) throw new Error('请填写内联轨道对象的名称')
  if (observer && entry.payloads.length) {
    value.payloads = entry.payloads.map((payload) => {
      const errors = validateStandardPayload(payload)
      if (errors.length) throw new Error(`${entry.name} / ${payload.payloadName}：${errors.join('；')}`)
      return { payloadName: payload.payloadName.trim(), ...standardPayloadFields(payload) }
    })
  }
  return value
}
