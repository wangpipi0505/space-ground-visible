/// <reference types="node" />
import { flushPromises, mount } from '../test/vueTestUtils'
import { setElementInput } from '../test/elementTestHelpers'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import '../test/installElementUI'
vi.mock('../api/client', () => ({
  ApiRequestError: class ApiRequestError extends Error {},
  getApi: vi.fn(),
  postApi: vi.fn(),
  putApi: vi.fn(),
  deleteApi: vi.fn(),
}))
import TargetVisibilityWindowsView from './TargetVisibilityWindowsView.vue'
import { postApi } from '../api/client'

/** 已知有效的两行根数（与后端用例同一来源），供蓝方 TLE 目标路径使用。 */
const TLE_LINE1 = '1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997'
const TLE_LINE2 = '2 25544  51.6396  46.5178 0004400  75.0248  50.3079 15.50175300448688'

/** 在某个条目容器内填写带 data-field 标记的 el-input（标记可能落在组件根或真实 input 上）。 */
async function fillField(wrapper, scopeSelector, field, value) {
  const root = wrapper.get(scopeSelector).find(`[data-field="${field}"]`)
  const control = root.element.matches('input, textarea') ? root : root.find('input, textarea')
  await control.setValue(value)
}

/** 通过 ElRadioGroup 公开的 input 事件切换单选组，避免依赖弹层细节。 */
async function setRadioGroup(wrapper, selector, value) {
  const group = wrapper
    .findAllComponents({ name: 'ElRadioGroup' })
    .find((candidate) => candidate.element.matches(selector))
  if (!group) throw new Error(`找不到选择器 ${selector} 对应的 ElRadioGroup`)
  group.vm.$emit('input', value)
  await flushPromises()
}

/** 添加一颗红方卫星并填全六根数（历元=计算时段起点）。 */
async function addValidRedSatellite(wrapper) {
  await wrapper.get('[data-test=add-red-satellite]').trigger('click')
  const scope = '[data-test=red-satellite-entry]'
  await fillField(wrapper, scope, 'semiMajorAxisM', '7278137')
  await fillField(wrapper, scope, 'eccentricity', '0')
  await fillField(wrapper, scope, 'inclinationDeg', '0')
  await fillField(wrapper, scope, 'raanDeg', '0')
  await fillField(wrapper, scope, 'argumentOfPerigeeDeg', '0')
  await fillField(wrapper, scope, 'meanAnomalyDeg', '0')
  await fillField(wrapper, scope, 'epochUtc', '2026-07-01T08:00:00Z')
}

/** 添加一个地面建筑目标并填全经纬高。 */
async function addValidGroundTarget(wrapper) {
  await wrapper.get('[data-test=add-ground-target]').trigger('click')
  const inputs = wrapper.get('[data-test=blue-ground-entry]').findAll('input')
  await inputs[1].setValue('110')
  await inputs[2].setValue('20')
  await inputs[3].setValue('5')
}

/** 最小可计算输入：一颗红方六根数卫星 + 一个地面建筑 + 开始/结束时间。 */
async function fillMinimalWindowInput(wrapper) {
  await addValidRedSatellite(wrapper)
  await addValidGroundTarget(wrapper)
  await setElementInput(wrapper, '[data-test=start-time]', '2026-07-01T08:00:00')
  await setElementInput(wrapper, '[data-test=end-time]', '2026-07-01T09:00:00')
}

describe('T38 目标可见窗口计算独立页面', () => {
  beforeEach(() => {
    vi.mocked(postApi).mockReset()
  })
  afterEach(() => {
    vi.mocked(postApi).mockReset()
  })

  /** 本地输入校验在发起任何请求前拦截：无红方卫星时点击计算直接提示。 */
  it('输入校验：无红方卫星时计算被拦截且不发起请求', async () => {
    const wrapper = mount(TargetVisibilityWindowsView)
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=compute-error]').text()).toContain('请至少添加一颗红方卫星')
    expect(vi.mocked(postApi)).not.toHaveBeenCalled()
    wrapper.destroy()
  })

  /** 轨道校验复用 utils/spaceOrbitInput 的中文文案：六根数缺失与历元非法分步拦截。 */
  it('输入校验：红方轨道字段缺失与历元非法沿用空间轨道文案', async () => {
    const wrapper = mount(TargetVisibilityWindowsView)
    await wrapper.get('[data-test=add-red-satellite]').trigger('click')
    await addValidGroundTarget(wrapper)
    await setElementInput(wrapper, '[data-test=start-time]', '2026-07-01T08:00:00')
    await setElementInput(wrapper, '[data-test=end-time]', '2026-07-01T09:00:00')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=compute-error]').text()).toContain('半长轴 (m)须为有限数值')
    expect(vi.mocked(postApi)).not.toHaveBeenCalled()
    // 只补历元仍缺六根数：继续拦截。
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'epochUtc', '2026-07-01T08:00:00Z')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=compute-error]').text()).toContain('半长轴 (m)须为有限数值')
    expect(vi.mocked(postApi)).not.toHaveBeenCalled()
    // 补全六根数但历元非法：文案切换为历元要求。
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'semiMajorAxisM', '7278137')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'eccentricity', '0')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'inclinationDeg', '0')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'raanDeg', '0')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'argumentOfPerigeeDeg', '0')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'meanAnomalyDeg', '0')
    await fillField(wrapper, '[data-test=red-satellite-entry]', 'epochUtc', 'not-a-time')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=compute-error]').text()).toContain('历元须为有效的 ISO UTC 时间')
    expect(vi.mocked(postApi)).not.toHaveBeenCalled()
    wrapper.destroy()
  })

  /** 请求体构造：propMode 派生映射、三类目标字段、时间二选一与缺省档位。 */
  it('请求体构造：propMode 映射与三类蓝方目标字段按 2.1 契约提交', async () => {
    vi.mocked(postApi).mockResolvedValue({ propagationMode: 'J2_RK4', satellites: [] })
    const wrapper = mount(TargetVisibilityWindowsView)
    await addValidRedSatellite(wrapper)
    // 蓝方空间目标（默认 TLE）+ 地面建筑。
    await wrapper.get('[data-test=add-satellite-target]').trigger('click')
    await fillField(wrapper, '[data-test=blue-satellite-entry]', 'line1', TLE_LINE1)
    await fillField(wrapper, '[data-test=blue-satellite-entry]', 'line2', TLE_LINE2)
    await addValidGroundTarget(wrapper)
    // 开始 + 时长（秒）路径：验证 endTimeUtc 推算与 propagationMode 缺省提交。
    await setElementInput(wrapper, '[data-test=start-time]', '2026-07-01T08:00:00')
    await setRadioGroup(wrapper, '[data-test=end-mode]', 'duration')
    await setElementInput(wrapper, '[data-test=duration-sec]', '3600')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(vi.mocked(postApi)).toHaveBeenCalledTimes(1)
    const [path, payload] = vi.mocked(postApi).mock.calls[0]
    expect(path).toBe('/visibility-windows')
    expect(payload.propagationMode).toBe('J2_RK4')
    expect(payload.startTimeUtc).toBe('2026-07-01T08:00:00.000Z')
    expect(payload.endTimeUtc).toBe('2026-07-01T09:00:00.000Z')
    expect(payload.satellites).toHaveLength(1)
    expect(payload.satellites[0].propMode).toBe('SIX_ELEMENTS')
    expect(payload.satellites[0].elements).toEqual({
      semiMajorAxisM: 7278137, eccentricity: 0, inclinationDeg: 0,
      raanDeg: 0, argumentOfPerigeeDeg: 0, meanAnomalyDeg: 0, epochUtc: '2026-07-01T08:00:00Z',
    })
    // STK06 缺陷1 回归：红方卫星显式提交标准双载荷（对空与后端缺省逐字段一致，
    // 对地为标准默认对地），缺省单对空口径在地面/对地几何场景会必然 0 行。
    expect(payload.satellites[0].payloads).toEqual([
      expect.objectContaining({
        payloadId: 'RED-1-SPACE', payloadName: '对空载荷', payloadType: 'SPACE',
        minDistanceKm: 1000, maxDistanceKm: 4000,
        azimuthMinDeg: 90, azimuthMaxDeg: 270,
        elevationMinDeg: -4, elevationMaxDeg: 60,
        angleRateDegPerSec: 0.3, sunAvoidHalfAngleDeg: 90, startupAngleRateDegPerSec: 0.07,
      }),
      expect.objectContaining({
        payloadId: 'RED-1-GROUND', payloadName: '对地载荷', payloadType: 'GROUND',
        minDistanceKm: 1000, maxDistanceKm: 4000,
        azimuthMinDeg: null, azimuthMaxDeg: null,
        elevationMinDeg: -91, elevationMaxDeg: 0,
        angleRateDegPerSec: 1, sunAvoidHalfAngleDeg: 45, startupAngleRateDegPerSec: null,
      }),
    ])
    expect(payload.targets).toHaveLength(2)
    expect(payload.targets[0].propMode).toBe('TLE')
    expect(payload.targets[0].tle).toEqual({ line1: TLE_LINE1, line2: TLE_LINE2 })
    expect(payload.targets[1]).toEqual({
      targetId: expect.any(String), name: expect.any(String), type: 'GROUND',
      longitudeDeg: 110, latitudeDeg: 20, heightM: 5,
    })
    wrapper.destroy()
  })

  /** M1：外推档位三档可选（J2_RK4 缺省 / TWO_BODY / HIGH_FIDELITY），选项在页面上可见。 */
  it('外推档位选项：三档可选', async () => {
    const wrapper = mount(TargetVisibilityWindowsView)
    const optionValues = wrapper
      .findAllComponents({ name: 'ElOption' })
      .map((option) => option.props('value'))
    expect(optionValues).toContain('J2_RK4')
    expect(optionValues).toContain('TWO_BODY')
    expect(optionValues).toContain('HIGH_FIDELITY')
    wrapper.destroy()
  })

  /** 窗口结果渲染：行头卫星列表（名称/目标数量/总时长）与行展开详情表（目标/载荷类型/起止/时长）。 */
  it('窗口结果渲染：行头卫星列表与行展开详情表', async () => {
    vi.mocked(postApi).mockResolvedValue({
      propagationMode: 'J2_RK4',
      startTimeUtc: '2026-07-01T08:00:00.000Z',
      endTimeUtc: '2026-07-01T09:00:00.000Z',
      satellites: [
        {
          satelliteId: 'RED-1', satelliteName: '红方卫星1', targetCount: 1, totalVisibleDurationSec: 120.5,
          windows: [
            { targetId: 'TS-1', targetName: '空间目标1', targetType: 'SATELLITE', payloadId: 'RED-1-SPACE',
              payloadName: '对空载荷', payloadType: 'SPACE',
              startTimeUtc: '2026-07-01T08:01:00Z', endTimeUtc: '2026-07-01T08:02:00Z', durationSec: 60 },
            { targetId: 'TS-1', targetName: '空间目标1', targetType: 'SATELLITE', payloadId: 'RED-1-SPACE',
              payloadName: '对空载荷', payloadType: 'SPACE',
              startTimeUtc: '2026-07-01T08:03:00Z', endTimeUtc: '2026-07-01T08:03:00.500Z', durationSec: 60.5 },
          ],
        },
        { satelliteId: 'RED-2', satelliteName: '红方卫星2', targetCount: 0, totalVisibleDurationSec: 0, windows: [] },
      ],
    })
    const wrapper = mount(TargetVisibilityWindowsView)
    await fillMinimalWindowInput(wrapper)
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    // 行头卫星列表：两行，行头统计字段渲染。
    const resultTable = wrapper.get('[data-test=windows-result-table]')
    expect(resultTable.text()).toContain('红方卫星1')
    expect(resultTable.text()).toContain('120.5')
    expect(resultTable.text()).toContain('红方卫星2')
    // 行展开详情表：展开第一颗卫星显示窗口行（目标名称/载荷类型/起止/时长）。
    await resultTable.get('.el-table__expand-icon').trigger('click')
    await flushPromises()
    const detail = wrapper.get('[data-test=window-detail-table]')
    expect(detail.text()).toContain('空间目标1')
    expect(detail.text()).toContain('对空')
    expect(detail.text()).toContain('2026-07-01T08:01:00Z')
    expect(detail.text()).toContain('60.5')
    // 展开零窗口卫星：显示无窗口提示而非空表格。
    const expandIcons = resultTable.findAll('.el-table__expand-icon')
    await expandIcons[1].trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=empty-satellite-windows]').text()).toContain('没有可见窗口')
    // 元数据行回显生效档位与时段。
    expect(wrapper.get('[data-test=windows-metadata]').text()).toContain('J2_RK4')
    wrapper.destroy()
  })

  /** 次入口"单时刻验证"：时间区切换为单一时刻，请求发往 2.5 接口并按判定行渲染。 */
  it('次入口切换：单时刻验证调 2.5 接口并渲染逐行判定', async () => {
    vi.mocked(postApi).mockResolvedValue({
      simulationTimeUtc: '2026-07-01T08:00:00.000Z',
      results: [
        { satelliteId: 'RED-1', satelliteName: '红方卫星1', payloadId: 'RED-1-SPACE', payloadName: '对空载荷',
          payloadType: 'SPACE', targetId: 'TG-1', targetName: '地面建筑1', targetType: 'GROUND',
          distanceM: 1234.5, alphaDeg: 178.2, azimuthDeg: 90.1, elevationDeg: 1.9,
          sunAvoidanceAngleDeg: 45.6, lineOfSightRateDegPerSec: 0.07, visible: true, firstFailedCondition: null },
        { satelliteId: 'RED-1', satelliteName: '红方卫星1', payloadId: 'RED-1-SPACE', payloadName: '对空载荷',
          payloadType: 'SPACE', targetId: 'TS-1', targetName: '空间目标1', targetType: 'SATELLITE',
          distanceM: 987654.3, alphaDeg: 95, azimuthDeg: 180, elevationDeg: 5,
          sunAvoidanceAngleDeg: 30, lineOfSightRateDegPerSec: 0.5, visible: false, firstFailedCondition: 'EARTH_BLOCK' },
      ],
    })
    const wrapper = mount(TargetVisibilityWindowsView)
    await addValidRedSatellite(wrapper)
    await addValidGroundTarget(wrapper)
    // 切换到单时刻验证：结束时间/时长输入区被单时刻提示取代。
    await setRadioGroup(wrapper, '[data-test=mode-switch]', 'instant')
    expect(wrapper.find('[data-test=end-mode]').exists()).toBe(false)
    expect(wrapper.find('[data-test=end-time]').exists()).toBe(false)
    await setElementInput(wrapper, '[data-test=start-time]', '2026-07-01T08:00:00')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    const [path, payload] = vi.mocked(postApi).mock.calls[0]
    expect(path).toBe('/visibility-check')
    expect(payload.simulationTimeUtc).toBe('2026-07-01T08:00:00.000Z')
    expect(payload).not.toHaveProperty('endTimeUtc')
    expect(payload).not.toHaveProperty('durationSec')
    expect(payload).not.toHaveProperty('propagationMode')
    expect(payload.satellites).toHaveLength(1)
    expect(payload.targets).toHaveLength(1)
    // 判定行渲染：可见/不可见标签与条件名、几何量。
    const instantTable = wrapper.get('[data-test=instant-result-table]')
    expect(instantTable.text()).toContain('地面建筑1')
    expect(instantTable.text()).toContain('1234.5')
    expect(instantTable.text()).toContain('可见')
    expect(instantTable.text()).toContain('EARTH_BLOCK')
    expect(wrapper.get('[data-test=instant-metadata]').text()).toContain('2026-07-01T08:00:00.000Z')
    // 切回窗口模式：请求重新发往 2.1 接口。
    vi.mocked(postApi).mockResolvedValue({ propagationMode: 'J2_RK4', satellites: [] })
    await setRadioGroup(wrapper, '[data-test=mode-switch]', 'windows')
    await setElementInput(wrapper, '[data-test=end-time]', '2026-07-01T09:00:00')
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(vi.mocked(postApi).mock.calls[1][0]).toBe('/visibility-windows')
    wrapper.destroy()
  })

  /** 失败分支：接口失败展示中文错误提示且不渲染结果表。 */
  it('失败分支：接口错误提示并保留空结果区', async () => {
    vi.mocked(postApi).mockRejectedValue(new Error('请求失败（HTTP 500）'))
    const wrapper = mount(TargetVisibilityWindowsView)
    await fillMinimalWindowInput(wrapper)
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=compute-error]').text()).toContain('请求失败（HTTP 500）')
    expect(wrapper.find('[data-test=windows-result-table]').exists()).toBe(false)
    // 修正后重算成功：错误提示消失、结果出现。
    vi.mocked(postApi).mockResolvedValue({
      propagationMode: 'J2_RK4', startTimeUtc: '2026-07-01T08:00:00.000Z', endTimeUtc: '2026-07-01T09:00:00.000Z',
      satellites: [{ satelliteId: 'RED-1', satelliteName: '红方卫星1', targetCount: 0, totalVisibleDurationSec: 0, windows: [] }],
    })
    await wrapper.get('[data-test=compute-target-windows]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test=compute-error]').exists()).toBe(false)
    expect(wrapper.get('[data-test=windows-result-table]').text()).toContain('红方卫星1')
    wrapper.destroy()
  })
})
