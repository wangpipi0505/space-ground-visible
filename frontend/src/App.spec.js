import { flushPromises, mount } from './test/vueTestUtils'
import ElementUI from 'element-ui'
import { describe, expect, it, vi } from 'vitest'
vi.mock('./api/client', () => ({
  ApiRequestError: class ApiRequestError extends Error {},
  getApi: vi
    .fn()
    .mockImplementation((path) =>
      Promise.resolve(path.includes('/satellites/page') ? { total: 0, pageNumber: 1, pageSize: 50, records: [] } : []),
    ),
  postApi: vi.fn().mockResolvedValue({}),
  putApi: vi.fn().mockResolvedValue({}),
  deleteApi: vi.fn().mockResolvedValue({}),
}))
import App from './App.vue'
import { getApi, postApi } from './api/client'
describe('App', () => {
  it('顶部标题跟随一级Tab切换，弹道和结果页不再残留空间规划标题', async () => {
    // 标题只依赖一级Tab状态；隔离各懒加载业务页，避免为验证标题额外发起各页面的接口请求。
    const wrapper = mount(App, {
      global: {
        plugins: [ElementUI],
        stubs: {
          TaskResultRecordsPanel: true,
          SpaceWindowSearchView: true,
          TargetVisibilityWindowsView: true,
          BallisticPayloadConfigurationView: true,
          BallisticFitView: true,
          BallisticSimulationView: true,
          BallisticRetimeView: true,
        },
      },
    })
    await flushPromises()
    const expected = {
      'tab-workbench': '空间目标可见窗口规划',
      'tab-records': '任务结果记录',
      'tab-space-window-search': '空间目标可见窗口计算',
      'tab-target-visibility-windows': '目标可见窗口计算',
      'tab-ballistic-payloads': '弹道目标可见窗口计算',
      'tab-ballistic-fit': '目标弹道拟合',
    }
    for (const [tab, title] of Object.entries(expected)) {
      await wrapper.get(`#${tab}`).trigger('click')
      await flushPromises()
      expect(wrapper.get('.workspace-title').text()).toBe(title)
    }
    wrapper.destroy()
  })
  it('空间窗口与目标可见窗口计算并列，弹道窗口同级，保留规划工作台及拟合子页', async () => {
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    expect(wrapper.findAll('.workspace-tabs > .el-tabs__header [role=tab]').map((tab) => tab.text())).toEqual([
      '规划工作台',
      '任务结果记录',
      '空间目标可见窗口计算',
      '目标可见窗口计算',
      '弹道目标可见窗口计算',
      '目标弹道拟合',
    ])
    await wrapper.get('#tab-ballistic-fit').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.ballistic-fit-tabs [role=tab]').map((tab) => tab.text())).toEqual([
      '102包轨迹拟合',
      '模拟弹道',
      '弹道重定时',
    ])
  })
  it('does not render health status controls in the page header', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.find('.workspace-status').exists()).toBe(false)
    expect(wrapper.find('.workspace-toolbar').text()).not.toContain('检查服务')
  })
  it('lays out satellite selection, link planning, and target planning side by side', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.find('[data-test="satellite-station-selection"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="satellite-station-links"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="target-visibility-planning"]').exists()).toBe(true)
    expect(wrapper.find('.planning-workbench').classes()).toContain('planning-workbench')
    expect(wrapper.findComponent({ name: 'ElSteps' }).exists()).toBe(false)
  })
  it('uses dedicated panels for station links and observation constraints', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.findComponent({ name: 'SatelliteStationLinkPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'ObservationConstraintPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'WindowSelectionPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'SatellitePayloadPanel' }).exists()).toBe(true)
    expect(wrapper.findComponent({ name: 'RawResponsePanel' }).exists()).toBe(false)
  })
  /** 顶层生产导航复用共用编辑器，离开弹道页不卸载草稿，空间工作台仍保持挂载。 */
  it('导航弹道配置后返回仍保留独立草稿与空间工作台', async () => {
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(
        path.includes('/satellites/page')
          ? { total: 1, pageNumber: 1, pageSize: 50, records: [{ id: 1, name: '星甲', modelType: 'TLE_SGP4' }] }
          : [],
      ),
    )
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    await flushPromises()
    expect(wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' }).exists()).toBe(false)
    await wrapper.get('#tab-ballistic-payloads').trigger('click')
    await flushPromises()
    const page = wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' })
    page.findComponent({ name: 'ElSelect' }).vm.$emit('input', [1])
    await flushPromises()
    const identity = page.find('[data-payload-id]').attributes('data-payload-id')
    await wrapper.get('#tab-workbench').trigger('click')
    await wrapper.get('#tab-ballistic-payloads').trigger('click')
    await flushPromises()
    expect(
      wrapper
        .findComponent({ name: 'BallisticPayloadConfigurationView' })
        .find('[data-payload-id]')
        .attributes('data-payload-id'),
    ).toBe(identity)
    expect(wrapper.find('[data-test="satellite-station-selection"]').exists()).toBe(true)
  })
  it('loads only the first satellite catalog page and sends target pagination parameters', async () => {
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': { total: 5414, pageNumber: 1, pageSize: 50, records: [] },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
      }
      return Promise.resolve(responses[path])
    })
    postApiMock.mockResolvedValue({ total: 25870, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2, 4] })
    const wrapper = mount(App, {
      global: { plugins: [ElementUI] },
    })
    await flushPromises()
    expect(getApiMock).toHaveBeenCalledWith('/satellites/page?pageNumber=1&pageSize=50')
    expect(getApiMock).not.toHaveBeenCalledWith('/satellites/options')
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()
    expect(postApiMock).toHaveBeenCalledWith(
      '/targets/query',
      expect.objectContaining({
        pageNumber: 1,
        pageSize: 50,
      }),
    )
    const targetQueryPayload = postApiMock.mock.calls.find(([path]) => path === '/targets/query')?.[1]
    expect(targetQueryPayload).not.toHaveProperty('epochStartTime')
    expect(targetQueryPayload).not.toHaveProperty('epochEndTime')
    expect(targetQueryPayload).not.toHaveProperty('planningStartTime')
    expect(targetQueryPayload).not.toHaveProperty('planningEndTime')
  })
  it('shows imported catalog fields and mass for satellites and targets', () => {
    const wrapper = mount(App, {
      global: { plugins: [ElementUI] },
    })
    const columnProps = wrapper.findAllComponents({ name: 'ElTableColumn' }).map((column) => column.props('prop'))
    for (const field of ['noradCatId', 'rcsSize', 'weight', 'launchDate', 'catalogComment']) {
      expect(columnProps.filter((prop) => prop === field)).toHaveLength(2)
    }
  })
  it('uses the selected downlink window as the only visibility planning time range', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': {
          total: 1,
          pageNumber: 1,
          pageSize: 50,
          records: [selectedSatellite],
        },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': {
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
        },
      }
      return Promise.resolve(responses[path])
    })
    postApiMock.mockImplementation((path) =>
      path === '/targets/query'
        ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] })
        : Promise.resolve({ results: [] }),
    )
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper
      .findComponent({ name: 'WindowSelectionPanel' })
      .vm.$emit('selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号')
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'sync')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()
    expect(postApiMock).toHaveBeenCalledWith(
      '/visibility/plan',
      expect.objectContaining({
        startTime: '2026-08-12T00:00:00.000Z',
        endTime: '2026-08-12T00:10:00.000Z',
      }),
    )
  })
  it('sends recommended illumination constraint with millisecond fine step', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': {
          total: 1,
          pageNumber: 1,
          pageSize: 50,
          records: [selectedSatellite],
        },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': {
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
              startupAngleRateDegPerSec: null,
            },
          ],
        },
      }
      return Promise.resolve(responses[path])
    })
    postApiMock.mockImplementation((path) =>
      path === '/targets/query'
        ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] })
        : Promise.resolve({ results: [] }),
    )
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper
      .findComponent({ name: 'WindowSelectionPanel' })
      .vm.$emit('selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号')
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'sync')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()
    expect(postApiMock).toHaveBeenCalledWith(
      '/visibility/plan',
      expect.objectContaining({
        coarseStepSec: 60,
        fineStepSec: 0.001,
        illuminationConstraint: {
          mode: 'ANY',
          observerStates: [],
          targetStates: [],
        },
      }),
    )
  })
  it('runs visibility planning as a background task and loads the finished result', async () => {
    const selectedSatellite = { id: 1, name: '观测卫星一号', modelType: 'TLE_SGP4' }
    const getApiMock = vi.mocked(getApi)
    const postApiMock = vi.mocked(postApi)
    getApiMock.mockImplementation((path) => {
      const responses = {
        '/health': { status: 'UP' },
        '/satellites/page?pageNumber=1&pageSize=50': {
          total: 1,
          pageNumber: 1,
          pageSize: 50,
          records: [selectedSatellite],
        },
        '/stations': [],
        '/defaults': { preGuardSec: 300, postGuardSec: 0, allowedGapSec: 0 },
        '/satellites/1/payload-profiles': {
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
        },
        '/visibility/tasks/task-1': { taskId: 'task-1', status: 'SUCCEEDED', totalPairs: 2, completedPairs: 2 },
        '/visibility/tasks/task-1/result': { results: [] },
      }
      return Promise.resolve(responses[path])
    })
    postApiMock.mockImplementation((path) =>
      path === '/visibility/tasks'
        ? Promise.resolve({ taskId: 'task-1' })
        : path === '/targets/query'
        ? Promise.resolve({ total: 1, pageNumber: 1, pageSize: 50, targets: [], targetIds: [2] })
        : Promise.resolve({ results: [] }),
    )
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    await flushPromises()
    await wrapper.get('[data-test="query-targets"]').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'TaskSatelliteSelectionStep' }).vm.$emit('toggle', selectedSatellite, true)
    await flushPromises()
    wrapper
      .findComponent({ name: 'WindowSelectionPanel' })
      .vm.$emit('selectPlanned', '2026-08-12T00:00:00Z', '2026-08-12T00:10:00Z', '下传窗口：观测卫星一号—地面站一号')
    await flushPromises()
    const planningStep = wrapper.findComponent({ name: 'VisibilityPlanningStep' })
    planningStep.vm.$emit('update:mode', 'task')
    await flushPromises()
    planningStep.vm.$emit('plan')
    await flushPromises()
    expect(postApiMock).toHaveBeenCalledWith(
      '/visibility/tasks',
      expect.objectContaining({
        startTime: '2026-08-12T00:00:00.000Z',
        endTime: '2026-08-12T00:10:00.000Z',
      }),
    )
    expect(getApiMock).toHaveBeenCalledWith('/visibility/tasks/task-1')
    expect(getApiMock).toHaveBeenCalledWith('/visibility/tasks/task-1/result')
  })
  /** 三来源各自撤销只改自己的数组；合并按实际fileId去重，tab保留组件和草稿。 */
  it('T25拟合模拟重定时引用隔离并供窗口及再次重定时选择', async () => {
    vi.mocked(getApi).mockImplementation((path) =>
      Promise.resolve(path.includes('/satellites/page') ? { total: 0, pageNumber: 1, pageSize: 50, records: [] } : []),
    )
    const wrapper = mount(App, { global: { plugins: [ElementUI] } })
    await flushPromises()
    const candidate = (id) => ({
      targetId: id,
      targetName: id,
      reference: { fileId: id, serverPath: `server/${id}.csv` },
    })
    await wrapper.get('#tab-ballistic-fit').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'BallisticFitView' }).vm.$emit('references', [candidate('拟合')])
    await wrapper.get('#tab-simulation').trigger('click')
    await flushPromises()
    wrapper.findComponent({ name: 'BallisticSimulationView' }).vm.$emit('references', [candidate('模拟')])
    await wrapper.get('#tab-ballistic-fit').trigger('click')
    await wrapper.get('#tab-retime').trigger('click')
    await flushPromises()
    const retime = wrapper.findComponent({ name: 'BallisticRetimeView' })
    retime.vm.$emit('references', [candidate('重定时'), candidate('模拟')])
    await flushPromises()
    expect(retime.props('generatedResults').map((item) => item.targetId)).toEqual(['模拟', '拟合', '重定时'])
    wrapper.findComponent({ name: 'BallisticFitView' }).vm.$emit('references', [])
    await flushPromises()
    expect(retime.props('generatedResults').map((item) => item.targetId)).toEqual(['模拟', '重定时'])
    await wrapper.get('#tab-ballistic-payloads').trigger('click')
    await flushPromises()
    expect(wrapper.findComponent({ name: 'BallisticPayloadConfigurationView' }).props('generatedResults')).toEqual(
      retime.props('generatedResults'),
    )
    expect(retime.exists()).toBe(true)
    wrapper.destroy()
  })
})
