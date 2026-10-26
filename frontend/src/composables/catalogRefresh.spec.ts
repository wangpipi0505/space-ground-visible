import { beforeEach, describe, expect, it, vi } from 'vitest'
import { getApi, postApi, putApi } from '../api/client'
import { useVisibilityWorkbench } from './useVisibilityWorkbench'
vi.mock('../api/client', () => ({ ApiRequestError: class extends Error {}, getApi: vi.fn(), postApi: vi.fn(), putApi: vi.fn() }))
function deferred() {
  let resolve!: (value: unknown) => void
  return { promise: new Promise<unknown>(finish => { resolve = finish }), resolve }
}
const targetPage = (id: number) => ({ targets: [{ id, name: `目标${id}`, modelType: 'KEPLER_6' }], targetIds: [id], total: 1, pageNumber: 1, pageSize: 50 })
const satellitePage = (records: Array<{ id: number; name: string; modelType: string }>) => ({ records, total: records.length, pageNumber: 1, pageSize: 50 })
describe('目录刷新边界', () => {
  beforeEach(() => vi.clearAllMocks())
  it.each(['旧刷新先完成','新刷新先完成'])('C07修复：重叠刷新仅最新代次发布，%s不能清除删除告警或提前解除屏障', async (order) => {
    const requests = [{ page: deferred(), options: deferred() }, { page: deferred(), options: deferred() }]
    let round = -1
    vi.mocked(getApi).mockImplementation(path => {
      if (path.includes('/satellites/page')) return requests[++round]!.page.promise as never
      if (path === '/satellites/options') return requests[round]!.options.promise as never
      return Promise.resolve([]) as never
    })
    vi.mocked(postApi).mockResolvedValue(targetPage(20) as never)
    const w = useVisibilityWorkbench()
    await w.queryTargets()
    w.selectedTaskSatellites.value = [{ id: 1, name: '星甲', modelType: 'KEPLER_6' }]
    w.satellitePayloadForms[1] = { payloadType: 'SPACE', minDistanceKm: 1234 }
    w.downlinkForm.preGuardSec = 999
    w.selectedWindowLabel.value = '保留窗口'
    w.visibilityTask.value = { taskId: 'running-old', status: 'RUNNING', totalPairs: 10, completedPairs: 3 }
    const first = w.refreshCatalogReferences(), second = w.refreshCatalogReferences()
    const finishOld = () => { requests[0]!.page.resolve(satellitePage([{ id: 1, name: '旧响应名称', modelType: 'KEPLER_6' }])); requests[0]!.options.resolve([{ id: 1, name: '旧响应名称' }]) }
    const finishNew = () => { requests[1]!.page.resolve(satellitePage([])); requests[1]!.options.resolve([]) }
    if (order === '旧刷新先完成') {
      finishOld(); await first
      expect(w.loadingReference.value).toBe(true)
      expect(w.catalogSelectionIssue.value).toContain('核对')
      finishNew(); await second
    } else {
      finishNew(); await second
      expect(w.catalogSelectionIssue.value).toContain('星甲')
      finishOld(); await first
    }
    expect(w.satellites.value).toEqual([])
    expect(w.catalogSelectionIssue.value).toContain('星甲')
    expect(w.selectedTaskSatellites.value[0]?.name).toBe('星甲')
    expect(w.selectedTargetIds.value).toEqual([20])
    expect(w.satellitePayloadForms[1]?.minDistanceKm).toBe(1234)
    expect(w.downlinkForm.preGuardSec).toBe(999)
    expect(w.selectedWindowLabel.value).toBe('保留窗口')
    expect(w.visibilityTask.value).toMatchObject({ taskId: 'running-old', completedPairs: 3 })
    expect(w.loadingReference.value).toBe(false)
  })
  it('C07修复：刷新中阻止新的下传和观测HTTP，既有运行任务/窗口/草稿保留', async () => {
    const options = deferred()
    vi.mocked(getApi).mockImplementation(path => Promise.resolve(path.includes('/satellites/page') ? satellitePage([]) : []) as never)
    vi.mocked(getApi).mockImplementation(path => path === '/satellites/options' ? options.promise as never : Promise.resolve(path.includes('/satellites/page') ? satellitePage([]) : []) as never)
    vi.mocked(postApi).mockImplementation(path => Promise.resolve(path === '/targets/query' ? targetPage(2) : { results: [], coverageWindows: [], satelliteStationWindows: [] }) as never)
    const w = useVisibilityWorkbench()
    await w.queryTargets()
    w.selectedTaskSatellites.value = [{ id: 1, name: '星甲', modelType: 'KEPLER_6' }]
    w.satellitePayloadConfigurations.value = { 1: { activePayloadType: 'SPACE', profiles: [{ payloadType: 'SPACE' }] } }
    w.satellitePayloadForms[1] = { payloadType: 'SPACE', minDistanceKm: 1234 }
    w.downlinkForm.stations = [{ stationId: 'D' }]; w.downlinkForm.links = [{ satelliteId: 1, stationId: 'D' }]
    w.selectPlannedWindow('2026-07-01T00:00:00Z','2026-07-01T01:00:00Z','保留窗口')
    w.visibilityPlanMode.value = 'sync'
    w.visibilityTask.value = { taskId: 'running-old', status: 'RUNNING', totalPairs: 10, completedPairs: 3 }; w.visibilityTaskRunning.value = true
    const refreshing = w.refreshCatalogReferences()
    await w.runVisibilityPlan(); await w.runDownlinkPlan()
    expect(vi.mocked(postApi).mock.calls.filter(([path]) => path !== '/targets/query')).toHaveLength(0)
    expect(w.visibilityTask.value).toMatchObject({ taskId: 'running-old', completedPairs: 3 })
    expect(w.visibilityTaskRunning.value).toBe(true)
    expect(w.selectedWindowLabel.value).toBe('保留窗口')
    expect(w.satellitePayloadForms[1]?.minDistanceKm).toBe(1234)
    options.resolve([]); await refreshing
  })
  it('C07修复：刷新之前已发出的旧分页及目标查询也不能覆盖最新目录与目标快照', async () => {
    const oldSatellite = deferred(), oldTarget = deferred()
    let pages = 0, targets = 0
    vi.mocked(getApi).mockImplementation(path => path.includes('/satellites/page') ? (++pages === 1 ? oldSatellite.promise as never : Promise.resolve(satellitePage([])) as never) : Promise.resolve([]) as never)
    vi.mocked(postApi).mockImplementation(() => (++targets === 2 ? oldTarget.promise : Promise.resolve(targetPage(targets === 1 ? 10 : 20))) as never)
    const w = useVisibilityWorkbench()
    await w.queryTargets()
    w.selectedTaskSatellites.value = [{ id: 1, name: '星甲', modelType: 'KEPLER_6' }]
    const oldPageRequest = w.queryTaskSatellites(), oldTargetRequest = w.queryTargets()
    await w.refreshCatalogReferences()
    expect(w.selectedTargetIds.value).toEqual([20])
    oldSatellite.resolve(satellitePage([{ id: 1, name: '旧分页', modelType: 'KEPLER_6' }])); oldTarget.resolve(targetPage(10))
    await Promise.all([oldPageRequest, oldTargetRequest])
    expect(w.satellites.value).toEqual([])
    expect(w.selectedTargetIds.value).toEqual([20])
    expect(w.targets.value[0]?.id).toBe(20)
    expect(w.catalogSelectionIssue.value).toContain('星甲')
  })

  it('刷新可选目录与目标但保留载荷草稿/约束/窗口/运行任务；已选删除对象阻止新提交', async () => {
    vi.mocked(getApi).mockImplementation(path => Promise.resolve(path.includes('/satellites/page') ? { records: [], total: 0, pageNumber: 1, pageSize: 50 } : path.includes('/catalog/items/') ? { records: [{ id: 1, catalogKey: 's1', deleted: true }], total: 1 } : path.includes('/payload-profiles') ? { profiles: [] } : []) as never)
    vi.mocked(postApi).mockResolvedValue({ targets: [], targetIds: [], total: 0, pageNumber: 1, pageSize: 50 } as never)
    const w = useVisibilityWorkbench()
    w.selectedTaskSatellites.value = [{ id: 1, name: '星甲', modelType: 'TLE_SGP4' }]
    w.satellitePayloadForms[1] = { payloadType: 'SPACE', minDistanceKm: 1234 }
    w.downlinkForm.preGuardSec = 999
    w.selectedWindowLabel.value = '保留窗口'
    w.visibilityTask.value = { taskId: 'old', status: 'RUNNING', totalPairs: 1, completedPairs: 0 }
    await w.queryTargets()
    await w.refreshCatalogReferences()
    expect(w.satellitePayloadForms[1]?.minDistanceKm).toBe(1234)
    expect(w.downlinkForm.preGuardSec).toBe(999)
    expect(w.selectedWindowLabel.value).toBe('保留窗口')
    expect(w.visibilityTask.value?.taskId).toBe('old')
    expect(w.catalogSelectionIssue.value).toContain('星甲')
    expect(postApi).toHaveBeenCalledTimes(2)
    await w.runVisibilityPlan()
    expect(postApi).toHaveBeenCalledTimes(2)
  })
  it('目录刷新时目标读取失败阻止新规划，不能沿用已删除目标的旧快照', async () => {
    vi.mocked(getApi).mockImplementation(path => Promise.resolve(path.includes('/satellites/page') ? { records: [], total: 0, pageNumber: 1, pageSize: 50 } : []) as never)
    vi.mocked(postApi).mockResolvedValueOnce({ targets: [], targetIds: [42], total: 1, pageNumber: 1, pageSize: 50 } as never).mockRejectedValueOnce(new Error('目标读取失败'))
    const w = useVisibilityWorkbench()
    await w.queryTargets()
    await w.refreshCatalogReferences()
    expect(w.catalogSelectionIssue.value).toContain('目录刷新失败')
  })
  it('旧载荷能力独立于导入开关，显式允许时按原合同实际保存', async () => {
    vi.mocked(getApi).mockResolvedValue({ enabled: false, writeAllowed: false, legacyPayloadWriteAllowed: true } as never)
    vi.mocked(putApi).mockResolvedValue({ activePayloadType: 'SPACE', profiles: [] } as never)
    const w = useVisibilityWorkbench()
    await w.refreshCapabilities()
    w.satellitePayloadForms[1] = { payloadType: 'SPACE', minDistanceKm: 1000, maxDistanceKm: 4000, azimuthMinDeg: 90, azimuthMaxDeg: 270, elevationMinDeg: -4, elevationMaxDeg: 60, angleRateDegPerSec: 0.3, sunAvoidHalfAngleDeg: 90, startupAngleRateDegPerSec: 0.07 }
    await w.saveSatellitePayload(1)
    expect(w.legacyPayloadWriteAllowed.value).toBe(true)
    expect(putApi).toHaveBeenCalledWith('/satellites/1/payload-profiles', expect.objectContaining({ minDistanceKm: 1000 }))
    vi.mocked(putApi).mockClear()
  })
  it('能力未知/关闭禁止旧载荷写，legacy允许与import无关', async () => {
    const w = useVisibilityWorkbench()
    w.satellitePayloadForms[1] = { payloadType: 'SPACE' }
    await w.saveSatellitePayload(1)
    expect(putApi).not.toHaveBeenCalled()
    expect(w.legacyPayloadWriteAllowed.value).toBe(false)
  })
})
