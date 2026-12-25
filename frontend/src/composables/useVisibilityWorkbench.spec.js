import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('../api/client', () => ({
  ApiRequestError: class ApiRequestError extends Error {},
  getApi: vi.fn().mockResolvedValue([]),
  postApi: vi.fn().mockResolvedValue({}),
  putApi: vi.fn().mockResolvedValue({}),
  deleteApi: vi.fn().mockResolvedValue({}),
}))
import { deleteApi, getApi, postApi, putApi } from '../api/client'
import { useVisibilityWorkbench } from './useVisibilityWorkbench'
/** 已按新载荷参数完成配置的卫星载荷响应。 */
const configuredPayload = {
  activePayloadType: 'SPACE',
  profiles: [
    {
      payloadType: 'SPACE',
      minDistanceKm: 1000,
      maxDistanceKm: 4000,
      azimuthMinDeg: 90,
      azimuthMaxDeg: 270,
      elevationMinDeg: -4,
      elevationMaxDeg: 60,
      angleRateDegPerSec: 0.3,
      sunAvoidHalfAngleDeg: 90,
      startupAngleRateDegPerSec: 0.07,
    },
  ],
}
/** 选中卫星、保存筛选快照并指定观测窗口，使可见性规划满足前置校验。 */
async function preparePlanning(workbench, targetIds = [2]) {
  workbench.toggleTaskSatellite({ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }, true)
  await vi.advanceTimersByTimeAsync(0)
  workbench.selectedTargetIds.value = targetIds
  workbench.selectPlannedWindow('2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号')
}
describe('useVisibilityWorkbench', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
      }
      return Promise.resolve(responses[path])
    })
  })
  afterEach(() => {
    vi.clearAllMocks()
    vi.useRealTimers()
  })
  /** 旧记录接口的无后缀时间也是 UTC；北京浏览器不能再把它解释为本地时间。 */
  it('按UTC解析无后缀历史时刻，保留Z与显式偏移的原时刻', () => {
    const workbench = useVisibilityWorkbench()
    const utc = workbench.formatTime('2026-07-01T10:00:00.000Z')
    expect(workbench.formatTime('2026-07-01T10:00:00.000')).toBe(utc)
    expect(workbench.formatTime('2026-07-01T18:00:00.000+08:00')).toBe(utc)
    expect(utc).toContain('18:00:00.000')
  })
  it('maps the new payload fields into the editable form', async () => {
    const workbench = useVisibilityWorkbench()
    workbench.toggleTaskSatellite({ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }, true)
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.satellitePayloadForms[1]).toEqual({
      payloadType: 'SPACE',
      minDistanceKm: 1000,
      maxDistanceKm: 4000,
      azimuthMinDeg: 90,
      azimuthMaxDeg: 270,
      elevationMinDeg: -4,
      elevationMaxDeg: 60,
      angleRateDegPerSec: 0.3,
      sunAvoidHalfAngleDeg: 90,
      startupAngleRateDegPerSec: 0.07,
    })
  })
  /** 单边清空姿态与非法数值必须在 HTTP 前拦截，不能交给 JSON.stringify 变成 null。 */
  it('阻止非法载荷保存并保护已保存配置', async () => {
    const workbench = useVisibilityWorkbench()
    workbench.toggleTaskSatellite({ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }, true)
    await vi.advanceTimersByTimeAsync(0)
    const original = JSON.stringify(workbench.satellitePayloadConfigurations.value[1])
    workbench.satellitePayloadForms[1].azimuthMinDeg = undefined
    await workbench.saveSatellitePayload(1)
    expect(putApi).not.toHaveBeenCalled()
    expect(JSON.stringify(workbench.satellitePayloadConfigurations.value[1])).toBe(original)
    workbench.satellitePayloadForms[1].azimuthMinDeg = 90
    workbench.satellitePayloadForms[1].minDistanceKm = Infinity
    await workbench.saveSatellitePayload(1)
    expect(putApi).not.toHaveBeenCalled()
  })
  /** 模拟持久化服务按类型更新；两次真实保存的请求必须只有十个标准字段。 */
  it('两类独立保存后切换回显原零负一与姿态空值', async () => {
    const workbench = useVisibilityWorkbench()
    workbench.toggleTaskSatellite({ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }, true)
    await vi.advanceTimersByTimeAsync(0)
    const profiles = [...configuredPayload.profiles]
    vi.mocked(putApi).mockImplementation((_path, payload) => {
      const saved = payload
      const index = profiles.findIndex((profile) => profile.payloadType === saved.payloadType)
      if (index < 0) profiles.push({ ...saved })
      else profiles[index] = { ...saved }
      return Promise.resolve({ activePayloadType: saved.payloadType, profiles: [...profiles] })
    })
    Object.assign(workbench.satellitePayloadForms[1], {
      angleRateDegPerSec: -1,
      startupAngleRateDegPerSec: -1,
      azimuthMinDeg: null,
      azimuthMaxDeg: null,
    })
    await workbench.saveSatellitePayload(1)
    workbench.selectSatellitePayloadType(1, 'GROUND')
    Object.assign(workbench.satellitePayloadForms[1], { angleRateDegPerSec: 0, minDistanceKm: 800 })
    await workbench.saveSatellitePayload(1)
    workbench.selectSatellitePayloadType(1, 'SPACE')
    expect(workbench.satellitePayloadForms[1]).toMatchObject({
      angleRateDegPerSec: -1,
      startupAngleRateDegPerSec: -1,
      azimuthMinDeg: null,
      azimuthMaxDeg: null,
      minDistanceKm: 1000,
    })
    workbench.selectSatellitePayloadType(1, 'GROUND')
    expect(workbench.satellitePayloadForms[1]).toMatchObject({
      angleRateDegPerSec: 0,
      minDistanceKm: 800,
      elevationMinDeg: -91,
    })
    expect(Object.keys(vi.mocked(putApi).mock.calls[0][1])).toHaveLength(10)
  })
  it('maps the document ground profile into the same editable fields without persisting its legacy marker', async () => {
    const groundPayload = {
      activePayloadType: 'GROUND',
      profiles: [
        {
          payloadType: 'GROUND',
          legacyGroundProfile: false,
          minDistanceKm: 800,
          maxDistanceKm: 3500,
          elevationMinDeg: -91,
          elevationMaxDeg: 0,
          angleRateDegPerSec: 1,
          sunAvoidHalfAngleDeg: 45,
          startupAngleRateDegPerSec: 1,
        },
      ],
    }
    vi.mocked(getApi).mockResolvedValue(groundPayload)
    const workbench = useVisibilityWorkbench()
    workbench.toggleTaskSatellite({ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }, true)
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.satellitePayloadForms[1]).toEqual({
      payloadType: 'GROUND',
      minDistanceKm: 800,
      maxDistanceKm: 3500,
      elevationMinDeg: -91,
      elevationMaxDeg: 0,
      angleRateDegPerSec: 1,
      sunAvoidHalfAngleDeg: 45,
      startupAngleRateDegPerSec: 1,
    })
  })
  /** 仅读历史米字段且保留缺省姿态响应；标准保存明确成对 null，不混发米/公里或只读标记。 */
  it('旧米profile读取换算且保存只发送标准公里字段', async () => {
    vi.mocked(getApi).mockResolvedValue({
      activePayloadType: 'SPACE',
      profiles: [
        {
          payloadType: 'SPACE',
          minDistanceM: 100000,
          maxDistanceM: 8000000,
          angleRateDegPerSec: 0,
          sunAvoidHalfAngleDeg: 0,
        },
      ],
    })
    const workbench = useVisibilityWorkbench()
    workbench.toggleTaskSatellite({ id: 1, name: '旧星', modelType: 'KEPLER_6' }, true)
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.satellitePayloadForms[1]).toMatchObject({
      minDistanceKm: 100,
      maxDistanceKm: 8000,
      minDistanceM: 100000,
      maxDistanceM: 8000000,
    })
    vi.mocked(putApi).mockResolvedValue({ activePayloadType: 'SPACE', profiles: configuredPayload.profiles })
    await workbench.saveSatellitePayload(1)
    expect(putApi).toHaveBeenCalledWith('/satellites/1/payload-profiles', {
      payloadType: 'SPACE',
      minDistanceKm: 100,
      maxDistanceKm: 8000,
      azimuthMinDeg: null,
      azimuthMaxDeg: null,
      elevationMinDeg: null,
      elevationMaxDeg: null,
      angleRateDegPerSec: 0,
      sunAvoidHalfAngleDeg: 0,
      startupAngleRateDegPerSec: null,
    })
  })
  it('submits the selected target IDs without repeating target filters during planning', async () => {
    const workbench = useVisibilityWorkbench()
    workbench.targetForm.minTleEpochCode = '23340'
    workbench.targetForm.maxApproximationDays = 14
    vi.mocked(postApi).mockResolvedValueOnce({
      total: 2,
      pageNumber: 1,
      pageSize: 50,
      targets: [],
      targetIds: [2, 4],
    })
    await workbench.queryTargets()
    expect(vi.mocked(postApi)).toHaveBeenCalledWith(
      '/targets/query',
      expect.objectContaining({
        minTleEpochCode: '23340',
      }),
    )
    const targetQueryPayload = vi.mocked(postApi).mock.calls[0][1]
    expect(targetQueryPayload).not.toHaveProperty('planningStartTime')
    expect(targetQueryPayload).not.toHaveProperty('planningEndTime')
    expect(targetQueryPayload).not.toHaveProperty('maxApproximationDays')
    expect(workbench.selectedTargetIds.value).toEqual([2, 4])
    await preparePlanning(workbench, [2, 4])
    workbench.visibilityPlanMode.value = 'sync'
    await workbench.runVisibilityPlan()
    expect(vi.mocked(postApi)).toHaveBeenCalledWith(
      '/visibility/plan',
      expect.objectContaining({
        targetIds: [2, 4],
        maxApproximationDays: 14,
      }),
    )
    const visibilityPlanPayload = vi.mocked(postApi).mock.calls[1][1]
    expect(visibilityPlanPayload).not.toHaveProperty('belongs')
    expect(visibilityPlanPayload).not.toHaveProperty('minWeight')
    expect(visibilityPlanPayload).not.toHaveProperty('minTleEpochCode')
    expect(visibilityPlanPayload).not.toHaveProperty('excludeNameRegex')
  })
  it('submits a background task, polls progress and loads the result', async () => {
    const taskResponses = {
      '/visibility/tasks/task-1': { taskId: 'task-1', status: 'RUNNING', totalPairs: 4, completedPairs: 1 },
      '/visibility/tasks/task-1/result': { results: [] },
    }
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        ...taskResponses,
      }
      return Promise.resolve(responses[path])
    })
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    workbench.visibilityPlanMode.value = 'task'
    vi.mocked(postApi).mockResolvedValue({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.visibilityTask.value).toMatchObject({ status: 'RUNNING', completedPairs: 1, totalPairs: 4 })
    expect(workbench.visibilityTaskProgressPercent.value).toBe(25)
    expect(workbench.visibilityTaskRunning.value).toBe(true)
    taskResponses['/visibility/tasks/task-1'] = {
      taskId: 'task-1',
      status: 'SUCCEEDED',
      totalPairs: 4,
      completedPairs: 4,
    }
    await vi.advanceTimersByTimeAsync(2000)
    expect(workbench.visibilityPlan.value).toEqual({ results: [] })
    expect(workbench.visibilityTaskRunning.value).toBe(false)
    expect(vi.mocked(getApi)).toHaveBeenCalledWith('/visibility/tasks/task-1/result')
  })
  it('stops polling and surfaces the error message when the task fails', async () => {
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/visibility/tasks/task-1': {
          taskId: 'task-1',
          status: 'FAILED',
          totalPairs: 4,
          completedPairs: 2,
          errorMessage: '轨道数据缺失',
        },
      }
      return Promise.resolve(responses[path])
    })
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    workbench.visibilityPlanMode.value = 'task'
    vi.mocked(postApi).mockResolvedValue({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.visibilityTask.value).toMatchObject({ status: 'FAILED', errorMessage: '轨道数据缺失' })
    expect(workbench.visibilityTaskRunning.value).toBe(false)
    expect(workbench.visibilityPlan.value).toBeNull()
  })
  it('真实CANCELLED取消响应停止轮询', async () => {
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/visibility/tasks/task-1': { taskId: 'task-1', status: 'RUNNING', totalPairs: 4, completedPairs: 1 },
      }
      return Promise.resolve(responses[path])
    })
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    workbench.visibilityPlanMode.value = 'task'
    vi.mocked(postApi).mockResolvedValue({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.visibilityTaskRunning.value).toBe(true)
    vi.mocked(deleteApi).mockResolvedValueOnce({
      taskId: 'task-1',
      status: 'CANCELLED',
      totalPairs: 4,
      completedPairs: 1,
    })
    await workbench.cancelVisibilityTaskPlan()
    await vi.advanceTimersByTimeAsync(0)
    expect(vi.mocked(deleteApi)).toHaveBeenCalledWith('/visibility/tasks/task-1')
    expect(workbench.visibilityTask.value).toMatchObject({ status: 'CANCELLED' })
    expect(workbench.visibilityTaskRunning.value).toBe(false)
  })
  /** DELETE只是接受取消时仍返回RUNNING，页面必须继续原轮询，直到服务真正进入终态。 */
  it('接受取消仍RUNNING时不伪造终态并轮询到真实CANCELLED', async () => {
    let status = 'RUNNING'
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(
        path.endsWith('/payload-profiles')
          ? configuredPayload
          : { taskId: 'task-1', status, totalPairs: 1, completedPairs: 0 },
      ),
    )
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    vi.mocked(deleteApi).mockResolvedValueOnce({
      taskId: 'task-1',
      status: 'RUNNING',
      totalPairs: 1,
      completedPairs: 0,
    })
    await workbench.cancelVisibilityTaskPlan()
    expect(workbench.visibilityTask.value?.status).toBe('RUNNING')
    expect(workbench.visibilityTaskRunning.value).toBe(true)
    status = 'CANCELLED'
    await vi.advanceTimersByTimeAsync(2000)
    expect(workbench.visibilityTask.value?.status).toBe('CANCELLED')
    expect(workbench.visibilityTaskRunning.value).toBe(false)
    expect(getApi).not.toHaveBeenCalledWith('/visibility/tasks/task-1/result')
  })
  /** 取消请求晚于成功发布时，使用服务器SUCCEEDED及真实结果，不能显示已取消。 */
  it('取消返回既有SUCCEEDED时保留成功并读取结果', async () => {
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(
        path.endsWith('/payload-profiles')
          ? configuredPayload
          : path.endsWith('/result')
          ? { results: [] }
          : { taskId: 'task-1', status: 'RUNNING', totalPairs: 1, completedPairs: 0 },
      ),
    )
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    vi.mocked(deleteApi).mockResolvedValueOnce({
      taskId: 'task-1',
      status: 'SUCCEEDED',
      totalPairs: 1,
      completedPairs: 1,
    })
    await workbench.cancelVisibilityTaskPlan()
    expect(workbench.visibilityTask.value?.status).toBe('SUCCEEDED')
    expect(workbench.visibilityPlan.value).toEqual({ results: [] })
    expect(workbench.visibilityTaskRunning.value).toBe(false)
  })
  /** DELETE迟到时，已由轮询确认的SUCCEEDED不能被旧RUNNING响应回退。 */
  it('迟到取消响应不能回退已确认成功', async () => {
    let status = 'RUNNING'
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(
        path.endsWith('/payload-profiles')
          ? configuredPayload
          : path.endsWith('/result')
          ? { results: [] }
          : { taskId: 'task-1', status, totalPairs: 1, completedPairs: 0 },
      ),
    )
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    let finishCancel
    vi.mocked(deleteApi).mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishCancel = resolve
        }),
    )
    const cancelling = workbench.cancelVisibilityTaskPlan()
    status = 'SUCCEEDED'
    await vi.advanceTimersByTimeAsync(2000)
    expect(workbench.visibilityTask.value?.status).toBe('SUCCEEDED')
    finishCancel({ taskId: 'task-1', status: 'RUNNING', totalPairs: 1, completedPairs: 0 })
    await cancelling
    expect(workbench.visibilityTask.value?.status).toBe('SUCCEEDED')
    expect(workbench.visibilityPlan.value).toEqual({ results: [] })
    expect(workbench.visibilityTaskRunning.value).toBe(false)
  })
  /** 前一个任务GET仍在传输时DELETE先确认CANCELLED，旧GET随后RUNNING不得恢复运行。 */
  it('迟到轮询响应不能回退取消终态', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    let finishPoll
    vi.mocked(getApi).mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishPoll = resolve
        }),
    )
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    vi.mocked(deleteApi).mockResolvedValueOnce({
      taskId: 'task-1',
      status: 'CANCELLED',
      totalPairs: 1,
      completedPairs: 0,
    })
    await workbench.cancelVisibilityTaskPlan()
    finishPoll({ taskId: 'task-1', status: 'RUNNING', totalPairs: 1, completedPairs: 0 })
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.visibilityTask.value?.status).toBe('CANCELLED')
    expect(workbench.visibilityTaskRunning.value).toBe(false)
  })
  /** 当前窗口/任务切换之后，旧DELETE不能写入新任务ID、进度或停止新轮询。 */
  it('旧取消回填不能污染新任务', async () => {
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(
        path.endsWith('/payload-profiles')
          ? configuredPayload
          : {
              taskId: path.endsWith('task-2') ? 'task-2' : 'task-1',
              status: 'RUNNING',
              totalPairs: 1,
              completedPairs: 0,
            },
      ),
    )
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    let finishCancel
    vi.mocked(deleteApi).mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishCancel = resolve
        }),
    )
    const cancelling = workbench.cancelVisibilityTaskPlan()
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-2' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    finishCancel({ taskId: 'task-1', status: 'CANCELLED', totalPairs: 1, completedPairs: 0 })
    await cancelling
    expect(workbench.visibilityTask.value?.taskId).toBe('task-2')
    expect(workbench.visibilityTask.value?.status).toBe('RUNNING')
    expect(workbench.visibilityTaskRunning.value).toBe(true)
    vi.clearAllTimers()
  })
  /** B2/T37：仿真未开始或停止时刻为空时，验证调用被直接拒绝且不发起任何请求。 */
  it('仿真未开始时验证调用被直接拒绝', async () => {
    const workbench = useVisibilityWorkbench()
    expect(workbench.currentMomentCheckState.value.disabled).toBe(true)
    await workbench.runCurrentMomentVisibilityCheck()
    expect(vi.mocked(postApi)).not.toHaveBeenCalled()
    expect(workbench.currentMomentCheckState.value.error).toBe('')
    expect(workbench.currentMomentCheckState.value.result).toBeNull()
  })
  /** B2/T37 停止时刻契约：仿真启动清空、同步规划正常结束写入结果面板最后显示时刻。 */
  it('同步规划成功写入停止时刻且运行中保持禁用', async () => {
    const workbench = useVisibilityWorkbench()
    expect(workbench.simulationStopTimeUtc.value).toBe('')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(true)
    await preparePlanning(workbench)
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    const planning = workbench.runVisibilityPlan()
    // 仿真启动即清空且运行中禁用；请求进行中按钮不可用。
    expect(workbench.simulationStopTimeUtc.value).toBe('')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(true)
    await planning
    expect(workbench.simulationStopTimeUtc.value).toBe('2026-08-12T00:10:00.000Z')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(false)
  })
  /** B2/T37 停止时刻契约：后台任务自然结束写入；重新规划先清空，失败不写入。 */
  it('后台任务自然结束写入停止时刻且重新规划先清空', async () => {
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/visibility/tasks/task-1': { taskId: 'task-1', status: 'RUNNING', totalPairs: 1, completedPairs: 0 },
      }
      return Promise.resolve(responses[path])
    })
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench)
    workbench.visibilityPlanMode.value = 'task'
    vi.mocked(postApi).mockResolvedValueOnce({ taskId: 'task-1' })
    await workbench.runVisibilityPlan()
    await vi.advanceTimersByTimeAsync(0)
    // 任务运行中：停止时刻为空，按钮禁用。
    expect(workbench.simulationStopTimeUtc.value).toBe('')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(true)
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/visibility/tasks/task-1': { taskId: 'task-1', status: 'SUCCEEDED', totalPairs: 1, completedPairs: 1 },
        '/visibility/tasks/task-1/result': { results: [] },
      }
      return Promise.resolve(responses[path])
    })
    await vi.advanceTimersByTimeAsync(2000)
    expect(workbench.visibilityPlan.value).toEqual({ results: [] })
    expect(workbench.simulationStopTimeUtc.value).toBe('2026-08-12T00:10:00.000Z')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(false)
    // 重新提交后台任务：仿真启动清空停止时刻与验证状态；提交失败后仍为空。
    vi.mocked(postApi).mockRejectedValueOnce(new Error('后台任务提交失败'))
    await workbench.runVisibilityPlan()
    expect(workbench.simulationStopTimeUtc.value).toBe('')
    expect(workbench.currentMomentCheckState.value.disabled).toBe(true)
    expect(workbench.currentMomentCheckState.value.result).toBeNull()
  })
  /**
   * B2/T37 请求构造：2.5 请求与结果面板共用同一停止时刻；红方卫星按目录模型
   * 内联（TLE_SGP4 两行根数 + 已保存活动载荷十字段），蓝方目标按规划目标集合内联
   * （KEPLER_6 六根数，实体无后缀历元按 UTC 补 Z）。
   */
  it('单时刻验证按同一次仿真停止时刻构造B1请求', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/satellites': [
          {
            id: 1,
            name: '观测卫星一号',
            modelType: 'TLE_SGP4',
            firstOrbit: '1 25544U 98067A   21275.51782528  .00016717  00000-0  10271-3 0  9990',
            secondOrbit: '2 25544  51.6416 247.4627 0006703 130.5362 325.0288 15.72125391307848',
          },
        ],
      }
      return Promise.resolve(responses[path])
    })
    const targetQueryPayloads = []
    const checkPayloads = []
    vi.mocked(postApi).mockImplementation(async (path, payload) => {
      if (path === '/targets/query') {
        targetQueryPayloads.push(payload)
        return {
          targets: [
            {
              id: 2,
              name: '目标二',
              modelType: 'KEPLER_6',
              semiMajorAxis: 7278137,
              eccentricity: 0,
              inclination: 50,
              raan: 30,
              argumentOfPerigee: 30,
              meanAnomaly: 0,
              epochTime: '2026-07-01T10:00:00',
            },
          ],
        }
      }
      if (path === '/visibility-check') {
        checkPayloads.push(payload)
        return { simulationTimeUtc: payload.simulationTimeUtc, results: [{ satelliteName: '观测卫星一号' }] }
      }
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(targetQueryPayloads).toEqual([{ targetIds: [2], pageNumber: 1, pageSize: 1 }])
    expect(checkPayloads).toHaveLength(1)
    expect(checkPayloads[0]).toEqual({
      simulationTimeUtc: '2026-08-12T00:10:00.000Z',
      satellites: [
        {
          satelliteId: '1',
          name: '观测卫星一号',
          propMode: 'TLE',
          tle: {
            line1: '1 25544U 98067A   21275.51782528  .00016717  00000-0  10271-3 0  9990',
            line2: '2 25544  51.6416 247.4627 0006703 130.5362 325.0288 15.72125391307848',
          },
          payloads: [
            {
              payloadType: 'SPACE',
              minDistanceKm: 1000,
              maxDistanceKm: 4000,
              azimuthMinDeg: 90,
              azimuthMaxDeg: 270,
              elevationMinDeg: -4,
              elevationMaxDeg: 60,
              angleRateDegPerSec: 0.3,
              sunAvoidHalfAngleDeg: 90,
              startupAngleRateDegPerSec: 0.07,
            },
          ],
        },
      ],
      targets: [
        {
          targetId: '2',
          name: '目标二',
          type: 'SATELLITE',
          propMode: 'SIX_ELEMENTS',
          elements: {
            semiMajorAxisM: 7278137,
            eccentricity: 0,
            inclinationDeg: 50,
            raanDeg: 30,
            argumentOfPerigeeDeg: 30,
            meanAnomalyDeg: 0,
            epochUtc: '2026-07-01T10:00:00Z',
          },
        },
      ],
    })
    expect(workbench.currentMomentCheckState.value.result).toEqual({
      simulationTimeUtc: '2026-08-12T00:10:00.000Z',
      results: [{ satelliteName: '观测卫星一号' }],
    })
    expect(workbench.currentMomentCheckState.value.stale).toBe(false)
    expect(workbench.currentMomentCheckState.value.error).toBe('')
  })
  /** 目录卫星为 KEPLER_6 时按六根数内联，分钟精度历元补秒与 Z；未知模型阻断。 */
  it('KEPLER_6卫星按六根数内联且未知模型阻断验证', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/satellites': [
          {
            id: 1,
            name: '观测卫星一号',
            modelType: 'KEPLER_6',
            semiMajorAxis: 7078137,
            eccentricity: 0,
            inclination: 50,
            raan: 0,
            argumentOfPerigee: 30,
            meanAnomaly: 0,
            epochTime: '2026-07-01T10:00',
          },
        ],
      }
      return Promise.resolve(responses[path])
    })
    // 第一次：未知模型目标阻断，不发起 2.5 请求。
    vi.mocked(postApi).mockImplementation(async (path) => {
      if (path === '/targets/query') {
        return { targets: [{ id: 2, name: '目标二', modelType: 'UNKNOWN_MODEL' }] }
      }
      if (path === '/visibility-check') throw new Error('不应发起 2.5 请求')
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.error).toContain('缺少可用轨道表示')
    expect(workbench.currentMomentCheckState.value.error).toContain('目标二')
    // 第二次：KEPLER_6 卫星与目标按六根数内联，分钟精度历元补 :00Z。
    vi.mocked(postApi).mockImplementation(async (path, payload) => {
      if (path === '/targets/query') {
        return {
          targets: [
            {
              id: 2,
              name: '目标二',
              modelType: 'KEPLER_6',
              semiMajorAxis: 7278137,
              eccentricity: 0,
              inclination: 50,
              raan: 30,
              argumentOfPerigee: 30,
              meanAnomaly: 0,
              epochTime: '2026-07-01T10:00:00',
            },
          ],
        }
      }
      if (path === '/visibility-check') return { simulationTimeUtc: payload.simulationTimeUtc, results: [] }
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.error).toBe('')
    const checkCall = vi
      .mocked(postApi)
      .mock.calls.filter(([path]) => path === '/visibility-check')
      .at(-1)
    expect(checkCall[1].satellites[0]).toMatchObject({
      satelliteId: '1',
      propMode: 'SIX_ELEMENTS',
      elements: { semiMajorAxisM: 7078137, epochUtc: '2026-07-01T10:00:00Z' },
    })
  })
  /** B2/T37 失败分支：2.5 接口失败保留旧结果并展示错误提示。 */
  it('单时刻验证失败保留旧结果并展示错误提示', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    const targetEntity = {
      id: 2,
      name: '目标二',
      modelType: 'TLE_SGP4',
      firstOrbit: '1 25544U 98067A   21275.51782528  .00016717  00000-0  10271-3 0  9990',
      secondOrbit: '2 25544  51.6416 247.4627 0006703 130.5362 325.0288 15.72125391307848',
    }
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/satellites': [{ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4', firstOrbit: targetEntity.firstOrbit, secondOrbit: targetEntity.secondOrbit }],
      }
      return Promise.resolve(responses[path])
    })
    vi.mocked(postApi).mockImplementation(async (path, payload) => {
      if (path === '/targets/query') return { targets: [targetEntity] }
      if (path === '/visibility-check') return { simulationTimeUtc: payload.simulationTimeUtc, results: [] }
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    const previousResult = workbench.currentMomentCheckState.value.result
    expect(previousResult).not.toBeNull()
    // 接口失败：旧结果保留，错误提示展示，加载态结束。
    vi.mocked(postApi).mockImplementation(async (path) => {
      if (path === '/targets/query') return { targets: [targetEntity] }
      if (path === '/visibility-check') throw new Error('仿真时刻不在弹道轨迹时间覆盖范围内')
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.error).toBe('仿真时刻不在弹道轨迹时间覆盖范围内')
    expect(workbench.currentMomentCheckState.value.result).toEqual(previousResult)
    expect(workbench.currentMomentCheckState.value.loading).toBe(false)
  })
  /** B2/T37：规划目标实体缺失（分页拉取不到）时阻断验证，绝不静默缩小验证范围。 */
  it('规划目标实体缺失时阻断验证且不调用2.5接口', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/satellites': [{ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4', firstOrbit: '1 X', secondOrbit: '2 X' }],
      }
      return Promise.resolve(responses[path])
    })
    vi.mocked(postApi).mockImplementation(async (path) => {
      if (path === '/targets/query') return { targets: [] }
      if (path === '/visibility-check') throw new Error('不应发起 2.5 请求')
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.error).toContain('缺少可用轨道表示')
    expect(
      vi.mocked(postApi).mock.calls.filter(([path]) => path === '/visibility-check'),
    ).toHaveLength(0)
  })
  /** B2/T37：历史锥角载荷无法内联为标准十字段，阻断验证并提示重新保存。 */
  it('历史锥角载荷阻断验证并提示重新保存', async () => {
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': {
          activePayloadType: 'GROUND',
          profiles: [
            {
              payloadType: 'GROUND',
              legacyGroundProfile: true,
              sensorFullConeAngleDeg: 57.5,
              maxDetectRangeKm: 3500,
              sunExclusionAngleDeg: 45,
            },
          ],
        },
      }
      return Promise.resolve(responses[path])
    })
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites': [{ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4', firstOrbit: '1 X', secondOrbit: '2 X' }],
      }
      return Promise.resolve(responses[path])
    })
    vi.mocked(postApi).mockImplementation(async (path) => {
      if (path === '/targets/query') {
        return { targets: [{ id: 2, name: '目标二', modelType: 'TLE_SGP4', firstOrbit: '1 X', secondOrbit: '2 X' }] }
      }
      if (path === '/visibility-check') throw new Error('不应发起 2.5 请求')
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.error).toContain('历史锥角配置')
    expect(
      vi.mocked(postApi).mock.calls.filter(([path]) => path === '/visibility-check'),
    ).toHaveLength(0)
  })
  /** B2/T37 已过期契约：请求参数或已保存载荷配置变更后旧结果标记过期，重验成功后清除。 */
  it('验证后参数或载荷配置变更标记已过期并要求重验', async () => {
    const workbench = useVisibilityWorkbench()
    await preparePlanning(workbench, [2])
    workbench.visibilityPlanMode.value = 'sync'
    vi.mocked(postApi).mockResolvedValueOnce({ results: [] })
    await workbench.runVisibilityPlan()
    vi.mocked(getApi).mockImplementation((path) => {
      const responses = {
        '/satellites/1/payload-profiles': configuredPayload,
        '/satellites': [{ id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4', firstOrbit: '1 X', secondOrbit: '2 X' }],
      }
      return Promise.resolve(responses[path])
    })
    vi.mocked(postApi).mockImplementation(async (path, payload) => {
      if (path === '/targets/query') {
        return { targets: [{ id: 2, name: '目标二', modelType: 'TLE_SGP4', firstOrbit: '1 X', secondOrbit: '2 X' }] }
      }
      if (path === '/visibility-check') return { simulationTimeUtc: payload.simulationTimeUtc, results: [] }
      throw new Error(`意外请求路径 ${path}`)
    })
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.stale).toBe(false)
    // 规划请求参数变化（粗选步长）→ 旧验证结果过期。
    workbench.visibilityForm.coarseStepSec = 61
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.currentMomentCheckState.value.stale).toBe(true)
    // 重新验证成功后过期标记清除。
    await workbench.runCurrentMomentVisibilityCheck()
    expect(workbench.currentMomentCheckState.value.stale).toBe(false)
    // 已保存载荷配置变化（活动载荷类型切换）→ 再次过期。
    workbench.satellitePayloadConfigurations.value = {
      ...workbench.satellitePayloadConfigurations.value,
      1: { ...workbench.satellitePayloadConfigurations.value[1], activePayloadType: 'GROUND' },
    }
    await vi.advanceTimersByTimeAsync(0)
    expect(workbench.currentMomentCheckState.value.stale).toBe(true)
  })
})
