import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

// 每例释放完整工作台及Element Plus副作用；不能让前例页面累积拖慢后续T25用例。
enableAutoUnmount(afterEach)

vi.mock('./api/client', () => ({
  ApiRequestError: class ApiRequestError extends Error {},
  getApi: vi.fn().mockResolvedValue([]),
  postApi: vi.fn().mockResolvedValue({}),
  putApi: vi.fn().mockResolvedValue({}),
  deleteApi: vi.fn().mockResolvedValue({}),
}))

import App from './App.vue'
import { getApi, postApi } from './api/client'

describe('App', () => {
  // 每个入口测试独立观察HTTP调用，目录变更刷新不能污染后续初始化的分页回归断言。
  beforeEach(() => vi.clearAllMocks())
  it('A06 弹道仅两个一级入口且拟合下三子页保留空间入口', async () => {
    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    expect(wrapper.findAll('.workspace-tabs > .el-tabs__header [role=tab]').map(tab => tab.text())).toEqual(['规划工作台','任务结果记录','目录管理','可视窗口计算','目标弹道拟合'])
    await wrapper.get('#tab-ballistic-fit').trigger('click'); await flushPromises()
    expect(wrapper.findAll('.ballistic-fit-tabs [role=tab]').map(tab => tab.text())).toEqual(['102包轨迹拟合','模拟弹道','弹道重定时'])
  })
  it('does not render health status controls in the page header', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.find('.workspace-status').exists()).toBe(false)
    expect(wrapper.find('.workspace-toolbar').text()).not.toContain('检查服务')
  })

  it('lays out satellite selection, link planning, and target planning side by side', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.find('[data-test="satellite-station-selection"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="satellite-station-links"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="target-visibility-planning"]').exists()).toBe(true)
    expect(wrapper.find('.planning-workbench').classes()).toContain('planning-workbench')
    expect(wrapper.findComponent({ name: 'ElSteps' }).exists()).toBe(false)
  })

  it('uses dedicated panels for station links and observation constraints', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementPlus] },
    })

    expect(wrapper.findComponent({ name: 'SatelliteStationLinkPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'ObservationConstraintPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'WindowSelectionPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'SatellitePayloadPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'RawResponsePanel' }).exists()).toBe(false)
  })

  /** 顶层生产导航复用共用编辑器，离开弹道页不卸载草稿，空间工作台仍保持挂载。 */
  it('导航弹道配置后返回仍保留独立草稿与空间工作台', async () => {
    vi.mocked(getApi).mockImplementation((path) => Promise.resolve(path.includes('/satellites/page')
      ? { total: 1, pageNumber: 1, pageSize: 50, records: [{ id: 1, name: '星甲', modelType: 'TLE_SGP4' }] }
      : []) as never)
    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' }).exists()).toBe(false)
    await wrapper.get('#tab-ballistic-payloads').trigger('click')
    await flushPromises()
    const page = wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' })
    page.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', [1])
    await flushPromises()
    const identity = page.find('[data-payload-id]').attributes('data-payload-id')
    await wrapper.get('#tab-workbench').trigger('click')
    await wrapper.get('#tab-ballistic-payloads').trigger('click')
    await flushPromises()
    expect(wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' }).find('[data-payload-id]').attributes('data-payload-id')).toBe(identity)
    expect(wrapper.find('[data-test="satellite-station-selection"]').exists()).toBe(true)
  })

  it('目录首次懒加载并保留挂载，变更只刷新引用且保留弹道草稿与保护参数', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ enabled: false, readAllowed: false, writeAllowed: false, deleteAllowed: false, legacyPayloadWriteAllowed: false, identityMode: 'DISABLED' }))))
    vi.mocked(getApi).mockImplementation(path => Promise.resolve(path.includes('/satellites/page') ? { total: 1, pageNumber: 1, pageSize: 50, records: [{ id: 1, name: '星甲', modelType: 'TLE_SGP4' }] } : path === '/defaults' ? { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 } : []) as never)
    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.findComponent({ name: 'CatalogManagement' }).exists()).toBe(false)
    await wrapper.get('#tab-ballistic-payloads').trigger('click'); await flushPromises()
    const ballistic = wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' })
    ballistic.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', [1]); await flushPromises()
    const identity = ballistic.find('[data-payload-id]').attributes('data-payload-id')
    const form = wrapper.findComponent({ name: 'DownlinkPlanningStep' }).props('form')
    form.preGuardSec = 777
    await wrapper.get('#tab-catalog').trigger('click'); await vi.dynamicImportSettled(); await flushPromises()
    const catalog = wrapper.findComponent({ name: 'CatalogManagement' })
    expect(catalog.exists()).toBe(true)
    const defaultsCalls = vi.mocked(getApi).mock.calls.filter(([path]) => path === '/defaults').length
    catalog.vm.$emit('changed'); await flushPromises()
    expect(form.preGuardSec).toBe(777)
    expect(vi.mocked(getApi).mock.calls.filter(([path]) => path === '/defaults')).toHaveLength(defaultsCalls)
    await wrapper.get('#tab-ballistic-payloads').trigger('click'); await flushPromises()
    expect(wrapper.findComponent({ name: 'CatalogManagement' }).exists()).toBe(true)
    expect(ballistic.find('[data-payload-id]').attributes('data-payload-id')).toBe(identity)
    wrapper.unmount(); vi.unstubAllGlobals()
  })

  it('C07修复：目录changed父事件建立刷新屏障，真实规划组件不能在引用核对前提交', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(JSON.stringify({ enabled: false, readAllowed: false, writeAllowed: false, deleteAllowed: false, legacyPayloadWriteAllowed: false, identityMode: 'DISABLED' }))))
    let finishOptions!: (value: unknown) => void
    vi.mocked(getApi).mockImplementation(path => path === '/satellites/options' ? new Promise(resolve => { finishOptions = resolve }) as never : Promise.resolve(path.includes('/satellites/page') ? { total: 1, pageNumber: 1, pageSize: 50, records: [{ id: 1, name: '星甲', modelType: 'TLE_SGP4' }] } : path === '/defaults' ? { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 } : path.endsWith('/payload-profiles') ? { activePayloadType: 'SPACE', profiles: [{ payloadType: 'SPACE' }] } : []) as never)
    vi.mocked(postApi).mockImplementation(path => Promise.resolve(path === '/targets/query' ? { targets: [], targetIds: [2], total: 1, pageNumber: 1, pageSize: 50 } : { results: [], coverageWindows: [], satelliteStationWindows: [] }) as never)
    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', { id: 1, name: '星甲', modelType: 'TLE_SGP4' }, true); await flushPromises()
    wrapper.findComponent({ name: 'TargetSelectionStep' }).vm.$emit('query'); await flushPromises()
    wrapper.findComponent({ name: 'WindowSelectionPanel' }).vm.$emit('selectPlanned','2026-07-01T00:00:00Z','2026-07-01T01:00:00Z','保留窗口'); await flushPromises()
    const downlink = wrapper.findComponent({ name: 'DownlinkPlanningStep' })
    Object.assign(downlink.props('form'), { stations: [{ stationId: 'D' }], links: [{ satelliteId: 1, stationId: 'D' }], preGuardSec: 777 })
    const planning = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planning.vm.$emit('update:mode','sync'); await flushPromises()
    await wrapper.get('#tab-catalog').trigger('click'); await vi.dynamicImportSettled(); await flushPromises()
    wrapper.findComponent({ name: 'CatalogManagement' }).vm.$emit('changed'); await flushPromises()
    await wrapper.get('#tab-workbench').trigger('click')
    planning.vm.$emit('plan'); await flushPromises()
    downlink.vm.$emit('plan'); await flushPromises()
    expect(vi.mocked(postApi).mock.calls.filter(([path]) => path !== '/targets/query')).toHaveLength(0)
    expect(wrapper.text()).toContain('核对')
    expect(downlink.props('form').preGuardSec).toBe(777)
    expect(planning.props('selectedWindowLabel')).toBe('保留窗口')
    finishOptions([{ id: 1, name: '星甲' }]); await flushPromises()
    wrapper.unmount(); vi.unstubAllGlobals()
  })

  it('loads only the first satellite catalog page and sends target pagination parameters', async () => {
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses: Record<string, unknown> = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': { total: 5414, pageNumber: 1, pageSize: 50, records: [] },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
      }
      return Promise.resolve(responses[path]) as never
    })
    postApiMock.mockResolvedValue({ total: 25870, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2, 4] })

    const wrapper = mount(App, {
      global: { plugins: [ElementPlus] },
    })
    await flushPromises()

    expect(getApiMock).toHaveBeenCalledWith('/satellites/page?pageNumber=1&pageSize=50')
    expect(getApiMock).not.toHaveBeenCalledWith('/satellites/options')

    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()

    expect(postApiMock).toHaveBeenCalledWith('/targets/query', expect.objectContaining({
      pageNumber: 1,
      pageSize: 50,
    }))
    const targetQueryPayload = postApiMock.mock.calls.find(([path]) => path === '/targets/query')?.[1]
    expect(targetQueryPayload).not.toHaveProperty('epochStartTime')
    expect(targetQueryPayload).not.toHaveProperty('epochEndTime')
    expect(targetQueryPayload).not.toHaveProperty('planningStartTime')
    expect(targetQueryPayload).not.toHaveProperty('planningEndTime')
  })

  it('shows imported catalog fields and mass for satellites and targets', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementPlus] },
    })

    const columnProps = wrapper.findAllComponents({ name: 'ElTableColumn' })
      .map((column) => column.props('prop'))

    for (const field of ['noradCatId', 'rcsSize', 'weight', 'launchDate', 'catalogComment']) {
      expect(columnProps.filter((prop) => prop === field)).toHaveLength(2)
    }
  })

  it('uses the selected downlink window as the only visibility planning time range', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses: Record<string, unknown> = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': { total: 1, pageNumber: 1, pageSize: 50, records: [selectedSatellite] },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': { activePayloadType: 'SPACE', profiles: [{
          payloadType: 'SPACE', minDistanceKm: 1000, maxDistanceKm: 4000,
          azimuthMinDeg: 90, azimuthMaxDeg: 270, elevationMinDeg: -4, elevationMaxDeg: 60,
          angleRateDegPerSec: 0.3, sunAvoidHalfAngleDeg: 90, startupAngleRateDegPerSec: 0.07,
        }] },
      }
      return Promise.resolve(responses[path]) as never
    })
    postApiMock.mockImplementation((path) => (
      path === '/targets/query'
        ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] }) as never
        : Promise.resolve({ results: [] }) as never
    ))

    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()

    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper.findComponent({ name: 'WindowSelectionPanel' }).vm.$emit(
      'selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号',
    )
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'sync')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()

    expect(postApiMock).toHaveBeenCalledWith('/visibility/plan', expect.objectContaining({
      startTime: '2026-08-12T00:00:00.000Z',
      endTime: '2026-08-12T00:10:00.000Z',
    }))
  })

  it('sends recommended illumination constraint with millisecond fine step', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses: Record<string, unknown> = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': { total: 1, pageNumber: 1, pageSize: 50, records: [selectedSatellite] },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': { activePayloadType: 'SPACE', profiles: [{
          payloadType: 'SPACE', minDistanceKm: 1000, maxDistanceKm: 4000,
          azimuthMinDeg: 90, azimuthMaxDeg: 270, elevationMinDeg: -4, elevationMaxDeg: 60,
          angleRateDegPerSec: 0.3, sunAvoidHalfAngleDeg: 90, startupAngleRateDegPerSec: null,
        }] },
      }
      return Promise.resolve(responses[path]) as never
    })
    postApiMock.mockImplementation((path) => (
      path === '/targets/query'
        ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] }) as never
        : Promise.resolve({ results: [] }) as never
    ))

    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper.findComponent({ name: 'WindowSelectionPanel' }).vm.$emit(
      'selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号',
    )
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'sync')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()

    expect(postApiMock).toHaveBeenCalledWith('/visibility/plan', expect.objectContaining({
      coarseStepSec: 60,
      fineStepSec: 0.001,
      illuminationConstraint: {
        mode: 'ANY', observerStates: [], targetStates: [],
      },
    }))
  })

  it('runs visibility planning as a background task and loads the finished result', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses: Record<string, unknown> = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': { total: 1, pageNumber: 1, pageSize: 50, records: [selectedSatellite] },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': { activePayloadType: 'SPACE', profiles: [{
          payloadType: 'SPACE', minDistanceKm: 1000, maxDistanceKm: 4000,
          azimuthMinDeg: 90, azimuthMaxDeg: 270, elevationMinDeg: -4, elevationMaxDeg: 60,
          angleRateDegPerSec: 0.3, sunAvoidHalfAngleDeg: 90, startupAngleRateDegPerSec: 0.07,
        }] },
        '/visibility/tasks/task-1': { taskId: 'task-1', status: 'SUCCEEDED', totalPairs: 2, completedPairs: 2 },
        '/visibility/tasks/task-1/result': { results: [] },
      }
      return Promise.resolve(responses[path]) as never
    })
    postApiMock.mockImplementation((path) => (
      path === '/visibility/tasks'
        ? Promise.resolve({ taskId: 'task-1' }) as never
        : path === '/targets/query'
          ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] }) as never
          : Promise.resolve({ results: [] }) as never
    ))

    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()

    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper.findComponent({ name: 'WindowSelectionPanel' }).vm.$emit(
      'selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号',
    )
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'task')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()

    expect(postApiMock).toHaveBeenCalledWith('/visibility/tasks', expect.objectContaining({
      startTime: '2026-08-12T00:00:00.000Z',
      endTime: '2026-08-12T00:10:00.000Z',
    }))
    expect(getApiMock).toHaveBeenCalledWith('/visibility/tasks/task-1')
    expect(getApiMock).toHaveBeenCalledWith('/visibility/tasks/task-1/result')
  })
  /** 三来源各自撤销只改自己的数组；合并按实际fileId去重，tab保留组件和草稿。 */
  it('T25拟合模拟重定时引用隔离并供窗口及再次重定时选择', async () => {
    vi.mocked(getApi).mockImplementation(path => Promise.resolve(path.includes('/satellites/page') ? { total: 0, pageNumber: 1, pageSize: 50, records: [] } : []) as never)
    const wrapper = mount(App, { global: { plugins: [ElementPlus] } })
    const candidate = (id: string) => ({ targetId: id, targetName: id, reference: { fileId: id, serverPath: `server/${id}.csv` } })
    await wrapper.get('#tab-ballistic-fit').trigger('click'); await flushPromises()
    wrapper.findComponent({ name: 'BallisticFitView' }).vm.$emit('references', [candidate('拟合')])
    await wrapper.get('#tab-simulation').trigger('click'); await flushPromises()
    wrapper.findComponent({ name: 'BallisticSimulationView' }).vm.$emit('references', [candidate('模拟')])
    await wrapper.get('#tab-ballistic-fit').trigger('click'); await wrapper.get('#tab-retime').trigger('click'); await flushPromises()
    const retime = wrapper.findComponent({ name: 'BallisticRetimeView' })
    retime.vm.$emit('references', [candidate('重定时'), candidate('模拟')]); await flushPromises()
    expect(retime.props('generatedResults').map((item: { targetId: string }) => item.targetId)).toEqual(['模拟', '拟合', '重定时'])
    wrapper.findComponent({ name: 'BallisticFitView' }).vm.$emit('references', []); await flushPromises()
    expect(retime.props('generatedResults').map((item: { targetId: string }) => item.targetId)).toEqual(['模拟', '重定时'])
    await wrapper.get('#tab-ballistic-payloads').trigger('click'); await flushPromises()
    expect(wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' }).props('generatedResults')).toEqual(retime.props('generatedResults'))
    expect(retime.exists()).toBe(true)
    wrapper.unmount()
  })

})
