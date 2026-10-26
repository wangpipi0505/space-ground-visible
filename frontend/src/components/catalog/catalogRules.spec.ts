import { describe, expect, it, vi, afterEach } from 'vitest'
import { effectScope } from 'vue'
import { buildPatch, editableValues, canCommit, canRollback, shiftDecimal } from './catalogRules'
import { useCatalogImport } from './useCatalogImport'
import type { CatalogBatch } from '../../api/catalog'

const batch = (extra = {}): CatalogBatch => ({ batchId: 'b1', catalogType: 'SATELLITE', status: 'VALIDATED', version: '9007199254740993', baseCatalogVersion: '1', totalRows: 1, errorRows: 0, warnRows: 1, ...extra })
describe('目录业务安全规则', () => {
  it('只移动十进制小数点，超安全整数和末位小数完全保留', () => {
    expect(shiftDecimal('9007199254740993.123456', -3)).toBe('9007199254740.993123456')
    expect(shiftDecimal('9007199254740.993123456', 3)).toBe('9007199254740993.123456')
    expect(shiftDecimal('0.000001', -3)).toBe('0.000000001')
    expect(() => shiftDecimal('1e3', -3)).toThrow()
  })
  it('TLE仅改变名称时不携带空Kepler字段或只读字段；显式清空与省略分开', () => {
    const item = { id: '9007199254740993', catalogKey: 's1', rowVersion: '1', modelType: 'TLE_SGP4', name: '旧名', comment: '备注' }
    const draft = editableValues(item, 'SATELLITE')
    expect(buildPatch(item, { ...draft, name: '新名', comment: '', payload: '坏数据' }, 'SATELLITE')).toEqual({ name: '新名', comment: null })
    expect(buildPatch(item, draft, 'SATELLITE')).toEqual({})
  })
  it('KEPLER名称编辑不会把米值经浮点数回写；修改公里只发实际改变字段', () => {
    const item = { catalogKey: 's1', rowVersion: 1, modelType: 'KEPLER_6', semiMajorAxis: '9007199254740993.123456', name: 'a' }
    const values = editableValues(item, 'SATELLITE')
    expect(values.semiMajorAxisKm).toBe('9007199254740.993123456')
    expect(buildPatch(item, { ...values, name: 'b' }, 'SATELLITE')).toEqual({ name: 'b' })
    expect(buildPatch(item, { ...values, semiMajorAxisKm: '7000.000001' }, 'SATELLITE')).toEqual({ semiMajorAxisKm: '7000.000001' })
  })
  it('ERROR、文件级issue、WARN认可与人工确认分别门控', () => {
    const check = { reason: '已核对本次目录更新差异', confirmText: '确认导入', checked: true, allowWarnings: true }
    expect(canCommit(batch(), check)).toBe(true)
    expect(canCommit(batch({ errorRows: 1 }), check)).toBe(false)
    expect(canCommit(batch({ issues: [{ level: 'ERROR', message: '文件错误' }] }), check)).toBe(false)
    expect(canCommit(batch(), { ...check, allowWarnings: false })).toBe(false)
    expect(canCommit(batch({ warnRows: 0, issues: [{ level: 'WARN', message: '文件警告' }] }), { ...check, allowWarnings: false })).toBe(false)
    expect(canCommit(batch(), { ...check, checked: false })).toBe(false)
  })
  it('回滚依据同类型当前目录版本，不依据筛选页第一行；反向SYSTEM成功批次同样允许', () => {
    expect(canRollback(batch({ status: 'COMMITTED', committedCatalogVersion: '4', format: 'SYSTEM' }), '4')).toBe(true)
    expect(canRollback(batch({ status: 'COMMITTED', committedCatalogVersion: '3' }), '4')).toBe(false)
    expect(canRollback(batch({ status: 'COMMITTED', committedCatalogVersion: '4' }), undefined)).toBe(false)
  })
})
describe('导入会话', () => {
  afterEach(() => vi.useRealTimers())
  it('返回上一步复用批次/幂等键，内容选项变化失效，迟到上传不可恢复旧批次', async () => {
    let resolve!: (b: CatalogBatch) => void
    const upload = vi.fn(() => new Promise<CatalogBatch>(r => { resolve = r }))
    const scope = effectScope()
    const flow = scope.run(() => useCatalogImport({ upload, getBatch: vi.fn(), validate: vi.fn(), commit: vi.fn() }))!
    flow.file.value = new File(['x'], 'a.json')
    const first = flow.start()
    const key = flow.uploadKey.value
    flow.options.sourceNote = '新说明'
    await Promise.resolve()
    resolve(batch())
    await first
    expect(flow.batch.value).toBeNull()
    expect(flow.uploadKey.value).not.toBe(key)
    upload.mockResolvedValue(batch())
    await flow.start()
    flow.step.value = 0
    await flow.start()
    expect(upload).toHaveBeenCalledTimes(2)
    scope.stop()
  })
  it('提交内容变化生成新幂等键，同内容网络重试沿用', async () => {
    const commit = vi.fn().mockRejectedValue(new Error('网络失败'))
    const scope = effectScope()
    const flow = scope.run(() => useCatalogImport({ upload: vi.fn().mockResolvedValue(batch()), getBatch: vi.fn(), validate: vi.fn(), commit }))!
    flow.file.value = new File(['x'], 'a.json')
    await flow.start()
    Object.assign(flow.confirmation, { reason: '已核对本次目录更新差异', confirmText: '确认导入', checked: true, allowWarnings: true })
    await flow.submit(); await flow.submit()
    expect(commit.mock.calls[0]![2]).toBe(commit.mock.calls[1]![2])
    flow.confirmation.reason = '重新核对过本次目录更新差异'
    await flow.submit()
    expect(commit.mock.calls[2]![2]).not.toBe(commit.mock.calls[1]![2])
    scope.stop()
  })
  it.each(['UPLOADED','PARSING','PARSED','VALIDATING'])('轮询%s有间隔、失败停止、手动重试及scope销毁清理', async (status) => {
    vi.useFakeTimers()
    const getBatch = vi.fn().mockRejectedValueOnce(new Error('网络失败')).mockResolvedValue(batch())
    const scope = effectScope()
    const flow = scope.run(() => useCatalogImport({ upload: vi.fn().mockResolvedValue(batch({ status })), getBatch, validate: vi.fn(), commit: vi.fn() }))!
    flow.file.value = new File(['x'], 'a.json')
    await flow.start()
    expect(getBatch).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1000)
    expect(flow.error.value).toContain('网络失败')
    await vi.advanceTimersByTimeAsync(5000)
    expect(getBatch).toHaveBeenCalledTimes(1)
    await flow.resume()
    expect(flow.batch.value?.status).toBe('VALIDATED')
    scope.stop()
    expect(vi.getTimerCount()).toBe(0)
  })
  it('提交响应丢失后重读COMMITTED统一通知一次，重复重读不重复刷新', async () => {
    const changed = vi.fn()
    const scope = effectScope()
    const flow = scope.run(() => useCatalogImport({ upload: vi.fn().mockResolvedValue(batch()), getBatch: vi.fn().mockResolvedValue(batch({ status: 'COMMITTED' })), validate: vi.fn(), commit: vi.fn().mockRejectedValue(new Error('响应丢失')) }, changed))!
    flow.file.value = new File(['x'], 'a.json')
    await flow.start()
    Object.assign(flow.confirmation, { reason: '已核对本次目录更新差异', confirmText: '确认导入', checked: true, allowWarnings: true })
    await flow.submit()
    expect(changed).not.toHaveBeenCalled()
    await flow.resume()
    expect(flow.batch.value?.status).toBe('COMMITTED')
    expect(changed).toHaveBeenCalledTimes(1)
    await flow.resume(); await flow.resume()
    expect(changed).toHaveBeenCalledTimes(1)
    scope.stop()
  })
  it('提交独立幂等键重试沿用，成功只发一次changed事件', async () => {
    const commit = vi.fn().mockRejectedValueOnce(new Error('网络失败')).mockResolvedValue(batch({ status: 'COMMITTED' }))
    const changed = vi.fn()
    const scope = effectScope()
    const flow = scope.run(() => useCatalogImport({ upload: vi.fn().mockResolvedValue(batch()), getBatch: vi.fn(), validate: vi.fn(), commit }, changed))!
    flow.file.value = new File(['x'], 'a.json')
    await flow.start()
    Object.assign(flow.confirmation, { reason: '已核对本次目录更新差异', confirmText: '确认导入', checked: true, allowWarnings: true })
    await flow.submit()
    await flow.submit()
    expect(commit.mock.calls[0]![2]).toBe(commit.mock.calls[1]![2])
    expect(commit.mock.calls[0]![2]).not.toBe(flow.uploadKey.value)
    expect(commit.mock.calls[0]![1].expectedVersion).toBe('9007199254740993')
    expect(changed).toHaveBeenCalledTimes(1)
    scope.stop()
  })
})
