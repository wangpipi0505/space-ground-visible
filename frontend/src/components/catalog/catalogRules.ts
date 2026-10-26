import type { CatalogBatch, CatalogType, Exact, Snapshot } from '../../api/catalog'
/** 只以字符串移动十进制小数点；不做浮点运算，也不接受会掩盖精度损失的科学记数法。 */
export function shiftDecimal(input: string, places: number): string {
  const match = /^([+-]?)(\d+)(?:\.(\d+))?$/.exec(input)
  if (!match) throw new Error('请填写普通十进制数值')
  const digits = match[2]! + (match[3] || '')
  const point = match[2]!.length + places
  const result = point <= 0 ? `0.${'0'.repeat(-point)}${digits}` : point >= digits.length ? digits + '0'.repeat(point - digits.length) : `${digits.slice(0, point)}.${digits.slice(point)}`
  const [integer, decimal] = result.split('.')
  const normalized = integer!.replace(/^0+(?=\d)/, '') + (decimal?.replace(/0+$/, '') ? `.${decimal.replace(/0+$/, '')}` : '')
  return (match[1] === '-' && /[1-9]/.test(normalized) ? '-' : '') + normalized
}
const common = ['name', 'country', 'weightKg', 'launchDate', 'rcsSize', 'comment']
const kepler = ['epochTime', 'semiMajorAxisKm', 'eccentricity', 'inclinationDeg', 'raanDeg', 'argPeriapsisDeg', 'meanAnomalyDeg']
const station = ['name', 'longitudeDeg', 'latitudeDeg', 'heightM', 'minElevationDeg', 'maxElevationDeg']
/** 模型不可在单项编辑中隐式转换；TLE只露出轨道两行，避免空Kepler字段污染旧轨道。 */
export function editableFields(item: Snapshot, type: CatalogType): string[] {
  return type === 'STATION' ? station : [...common, ...(type === 'TARGET' ? ['belong'] : []), ...(item.modelType === 'TLE_SGP4' ? ['firstOrbit', 'secondOrbit'] : kepler)]
}
export function editableValues(item: Snapshot, type: CatalogType): Record<string, string> {
  return Object.fromEntries(editableFields(item, type).map(field => [field, field === 'semiMajorAxisKm' ? (item.semiMajorAxis == null ? '' : shiftDecimal(String(item.semiMajorAxis), -3)) : String(item[field] ?? '')]))
}
/** 无键保留、空文本变显式null、有文本只发送真实改变；白名单外的只读标识与payload永不回传。 */
export function buildPatch(item: Snapshot, draft: Record<string, string>, type: CatalogType): Snapshot {
  const original = editableValues(item, type)
  return Object.fromEntries(editableFields(item, type).filter(field => draft[field] !== undefined && draft[field] !== original[field]).map(field => [field, draft[field] === '' ? null : draft[field]]))
}
export interface Confirmation { reason: string; confirmText: string; checked: boolean; allowWarnings: boolean }
export const validReason = (reason: string) => reason.trim().length >= 10 && reason.trim().length <= 200 && !reason.includes('\0')
export function canCommit(batch: CatalogBatch | null, form: Confirmation): boolean {
  return !!batch && batch.status === 'VALIDATED' && batch.errorRows === 0 && !batch.issues?.some(i => i.level === 'ERROR') && validReason(form.reason) && form.confirmText === '确认导入' && form.checked && (form.allowWarnings || !(batch.warnRows || batch.issues?.some(i => i.level === 'WARN')))
}
export function canRollback(batch: CatalogBatch, currentVersion?: Exact): boolean {
  return batch.status === 'COMMITTED' && currentVersion !== undefined && batch.committedCatalogVersion != null && String(batch.committedCatalogVersion) === String(currentVersion)
}
export const fieldLabels: Record<string, string> = { name: '名称', country: '国家', weightKg: '质量（千克）', launchDate: '发射日期', rcsSize: '雷达截面分类', comment: '备注', belong: '目标归属', firstOrbit: 'TLE 第一行', secondOrbit: 'TLE 第二行', epochTime: '历元（UTC）', semiMajorAxisKm: '半长轴（公里）', semiMajorAxisM: '半长轴（米）', semiMajorAxis: '半长轴（米）', eccentricity: '偏心率', inclinationDeg: '轨道倾角（度）', raanDeg: '升交点赤经（度）', argPeriapsisDeg: '近地点幅角（度）', meanAnomalyDeg: '平近点角（度）', longitudeDeg: '经度（度）', latitudeDeg: '纬度（度）', heightM: '高度（米）', minElevationDeg: '最小仰角（度）', maxElevationDeg: '最大仰角（度）' }
/** 差异显示区区分缺键与显式null，不能用空串合并两种语义。 */
export function displayValue(value: unknown): string { return value === undefined ? '未提供（保留）' : value === null ? '空值' : typeof value === 'object' ? JSON.stringify(value) : String(value) }
