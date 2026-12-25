import { mount } from '../test/vueTestUtils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'
import CurrentMomentVisibilityCheck from './CurrentMomentVisibilityCheck.vue'

/** 2.5 接口成功响应样例：一行不可见（带条件名）、一行可见（无条件名）、一行几何量缺失。 */
const checkResult = {
  simulationTimeUtc: '2026-08-12T00:10:00.000Z',
  results: [
    {
      satelliteId: '1',
      satelliteName: '观测星一',
      payloadId: null,
      payloadName: null,
      payloadType: 'SPACE',
      targetId: '2',
      targetName: '目标二',
      targetType: 'SATELLITE',
      distanceM: 1234567.891,
      alphaDeg: '57.497900',
      azimuthDeg: '123.456789',
      elevationDeg: '-32.502100',
      sunAvoidanceAngleDeg: '45.000000',
      lineOfSightRateDegPerSec: '0.060209',
      visible: false,
      firstFailedCondition: 'DISTANCE',
    },
    {
      satelliteId: '1',
      satelliteName: '观测星一',
      payloadId: null,
      payloadName: null,
      payloadType: 'GROUND',
      targetId: '2',
      targetName: '目标二',
      targetType: 'SATELLITE',
      distanceM: 1234567.891,
      alphaDeg: '57.497900',
      azimuthDeg: '123.456789',
      elevationDeg: '-32.502100',
      sunAvoidanceAngleDeg: '45.000000',
      lineOfSightRateDegPerSec: '0.060209',
      visible: true,
      firstFailedCondition: null,
    },
    {
      satelliteId: '1',
      satelliteName: '观测星一',
      payloadId: null,
      payloadName: null,
      payloadType: 'SPACE',
      targetId: '3',
      targetName: '退化目标',
      targetType: 'SATELLITE',
      distanceM: 100,
      alphaDeg: null,
      azimuthDeg: null,
      elevationDeg: null,
      sunAvoidanceAngleDeg: null,
      lineOfSightRateDegPerSec: '0.000000',
      visible: false,
      firstFailedCondition: 'EARTH_BLOCK',
    },
  ],
}

/** 组装组件必需属性，用例按需覆盖。 */
function baseProps(overrides = {}) {
  return {
    stopTime: '2026-08-12T00:10:00.000Z',
    disabled: false,
    loading: false,
    stale: false,
    result: null,
    error: '',
    formatTime: (time) => time,
    ...overrides,
  }
}

describe('CurrentMomentVisibilityCheck', () => {
  it('仿真未开始或运行中禁用按钮且不透发check事件', async () => {
    const wrapper = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ disabled: true, stopTime: '' }),
    })
    const button = wrapper.get('[data-test="current-moment-check-button"]')
    expect(button.attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-test="current-moment-stop-time"]').text()).toContain('仿真完成后自动记录验证时刻')
    await button.trigger('click')
    expect(wrapper.emitted('check')).toBeUndefined()
  })
  it('停止时刻写入后按钮可用并展示同一ISO UTC时刻', async () => {
    const wrapper = mount(CurrentMomentVisibilityCheck, {
      props: baseProps(),
    })
    expect(wrapper.get('[data-test="current-moment-stop-time"]').text()).toContain('2026-08-12T00:10:00.000Z')
    expect(wrapper.get('[data-test="current-moment-check-button"]').attributes('disabled')).toBeUndefined()
    await wrapper.get('[data-test="current-moment-check-button"]').trigger('click')
    expect(wrapper.emitted('check')).toHaveLength(1)
  })
  it('验证进行中按钮展示加载态并保持禁用', () => {
    const wrapper = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ loading: true }),
    })
    const button = wrapper.get('[data-test="current-moment-check-button"]')
    expect(button.classes()).toContain('is-loading')
    expect(button.attributes('disabled')).toBeDefined()
  })
  it('按2.5输出渲染d/α/λ/E/θ/ω/判定/条件名结果表', async () => {
    const wrapper = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ result: checkResult }),
    })
    // Element UI 表格行在挂载后异步渲染，需等两次 nextTick 后表体才出现。
    await nextTick()
    await nextTick()
    const headerText = wrapper.get('[data-test="current-moment-check-table"]').text()
    expect(headerText).toContain('距离d（米）')
    expect(headerText).toContain('α（度）')
    expect(headerText).toContain('λ（度）')
    expect(headerText).toContain('E（度）')
    expect(headerText).toContain('θ（度）')
    expect(headerText).toContain('ω（度/秒）')
    expect(headerText).toContain('判定')
    expect(headerText).toContain('首个未满足条件')
    const rows = wrapper.findAll('[data-test="current-moment-check-table"] tbody tr')
    expect(rows).toHaveLength(3)
    // 第一行：不可见 + 条件名 DISTANCE + 身份与几何量。
    expect(rows[0].text()).toContain('观测星一')
    expect(rows[0].text()).toContain('对空')
    expect(rows[0].text()).toContain('目标二')
    expect(rows[0].text()).toContain('1234567.891')
    expect(rows[0].text()).toContain('57.497900')
    expect(rows[0].text()).toContain('123.456789')
    expect(rows[0].text()).toContain('-32.502100')
    expect(rows[0].text()).toContain('45.000000')
    expect(rows[0].text()).toContain('0.060209')
    expect(rows[0].text()).toContain('不可见')
    expect(rows[0].text()).toContain('DISTANCE')
    // 第二行：可见行条件名占位。
    expect(rows[1].text()).toContain('对地')
    expect(rows[1].text()).toContain('可见')
    expect(rows[1].text()).toContain('—')
    // 第三行：参考系退化时几何量按 null 输出占位符。
    expect(rows[2].text()).toContain('退化目标')
    expect(rows[2].text()).toContain('EARTH_BLOCK')
  })
  it('接口失败时展示错误提示且保留旧结果', () => {
    const wrapper = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ result: checkResult, error: '服务器内部错误' }),
    })
    expect(wrapper.get('[data-test="current-moment-check-error"]').text()).toContain('服务器内部错误')
    // 失败保留旧结果：结果表仍在，供用户对照。
    expect(wrapper.find('[data-test="current-moment-check-table"]').exists()).toBe(true)
  })
  it('参数或载荷配置变更后过期标记提示重新验证', () => {
    const stale = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ result: checkResult, stale: true }),
    })
    expect(stale.get('[data-test="current-moment-check-stale"]').text()).toContain('结果已过期，请重新验证')
    const staleWithoutResult = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ stale: true }),
    })
    expect(staleWithoutResult.find('[data-test="current-moment-check-stale"]').exists()).toBe(false)
    const fresh = mount(CurrentMomentVisibilityCheck, {
      props: baseProps({ result: checkResult, stale: false }),
    })
    expect(fresh.find('[data-test="current-moment-check-stale"]').exists()).toBe(false)
  })
})
