import { flushPromises, mount } from '../test/vueTestUtils'
import { describe, expect, it } from 'vitest'
import BallisticWindowResults from './BallisticWindowResults.vue'
import { setElementSelect } from '../test/elementTestHelpers'
import '../test/installElementUI'
/** 固定人工HTTP结构夹具仅验证呈现，不当作数值黄金；真实数值另由Chrome接原Java验证。 */
describe('T22 原结果层级与真实点展示', () => {
  const constraint = {
    payloadType: 'SPACE',
    maxDetectRangeKm: 0,
    sunExclusionAngleDeg: 0,
    simpleConeHalfAngleDeg: null,
    halfConeAngleDeg: null,
    innerConeAngleDeg: null,
    outerConeAngleDeg: null,
  }
  const window = {
    startTime: '2026/07/01 00:00:00.000',
    endTime: '2026/07/01 00:00:02.000',
    startJ2000Sec: 1,
    endJ2000Sec: 3,
    durationSeconds: 2,
  }
  const points = [179, -179].map((longitudeDeg, index) => ({
    longitudeDeg,
    latitudeDeg: 1,
    heightM: 12000,
    absoluteTimeJ2000Sec: index + 1,
    absoluteTimeUtc: window.startTime,
    relativeTimeSec: index,
    sourceTrajectoryUtc: window.startTime,
  }))
  function offset(n, arcs = true) {
    return {
      offsetSecond: n,
      launchTimeUtc: window.startTime,
      launchTimeJ2000Sec: 1,
      payloadType: 'SPACE',
      visibilityConstraint: constraint,
      visibleArcCount: arcs ? 2 : 0,
      visiblePointCount: arcs ? 4 : 0,
      visibleDurationSec: arcs ? 4 : 0,
      finalVisibleWindow: arcs ? window : null,
      targets: [],
      visibleSatellites: arcs
        ? [
            {
              satelliteId: 'S1',
              satelliteName: '星甲',
              satelliteIndex: 0,
              finalVisibleWindow: window,
              payloadResults: [
                {
                  payloadId: 'P1',
                  payloadName: '独立载荷',
                  payloadType: 'SPACE',
                  visibilityConstraint: constraint,
                  finalVisibleWindow: window,
                  targets: [
                    {
                      targetId: 'T1',
                      targetName: '目标甲',
                      payloadId: 'P1',
                      payloadName: '独立载荷',
                      payloadType: 'SPACE',
                      visibleArcs: [1, 2].map((arcIndex) => ({
                        ...window,
                        arcIndex,
                        payloadId: 'P1',
                        payloadName: '独立载荷',
                        payloadType: 'SPACE',
                        pointCount: 2,
                        trajectoryPoints: points,
                      })),
                    },
                  ],
                },
              ],
            },
          ]
        : [],
    }
  }
  it('全部偏移可选、两弧层级及点表保持服务累计，跨180度不画贯穿假线', async () => {
    const allResults = [offset(10), offset(20, false), offset(30)]
    const result = {
      referenceUtc: 'UTC',
      payloadResults: [{ payloadType: 'SPACE', best: allResults[2], allResults }],
    }
    const wrapper = mount(BallisticWindowResults, { props: { result, pointOutput: 1 } })
    await flushPromises()
    expect(wrapper.getComponent('[data-test=offset-select]').findAllComponents({ name: 'ElOption' })).toHaveLength(3)
    expect(wrapper.text()).toContain('星甲')
    expect(wrapper.text()).toContain('独立载荷')
    expect(wrapper.text()).toContain('目标甲')
    expect(wrapper.findAll('[data-test=show-trajectory]')).toHaveLength(2)
    await wrapper.findAll('[data-test=show-trajectory]')[0].trigger('click')
    expect(wrapper.text()).toContain('12000')
    expect(wrapper.get('[data-test=longitude-path]').attributes('d')?.match(/M/g)).toHaveLength(2)
    expect(wrapper.text()).toContain('4 秒')
    await setElementSelect(wrapper, '[data-test=offset-select]', 1)
    expect(wrapper.text()).toContain('该偏移没有可见卫星或弧段')
    expect(wrapper.find('[data-test=trajectory-view]').exists()).toBe(false)
    await wrapper.get('[data-test=edit-payloads]').trigger('click')
    expect(wrapper.emitted('edit')?.at(-1)).toEqual(['payloads'])
    await wrapper.get('[data-test=edit-search]').trigger('click')
    expect(wrapper.emitted('edit')?.at(-1)).toEqual(['search'])
  })
  it('point0和全空如实说明，不生成人工轨迹', async () => {
    const value = offset(10)
    value.visibleSatellites[0].payloadResults[0].targets[0].visibleArcs.forEach((arc) => {
      arc.trajectoryPoints = []
    })
    const wrapper = mount(BallisticWindowResults, {
      props: {
        result: {
          referenceUtc: 'UTC',
          payloadResults: [{ payloadType: 'SPACE', best: value, allResults: [value] }],
        },
        pointOutput: 0,
      },
    })
    await flushPromises()
    await wrapper.findAll('[data-test=show-trajectory]')[0].trigger('click')
    expect(wrapper.text()).toContain('本次轨迹点输出为0')
    expect(wrapper.find('svg[role=img]').exists()).toBe(false)
    await wrapper.setProps({
      result: {
        referenceUtc: 'UTC',
        payloadResults: [],
      },
    })
    expect(wrapper.text()).toContain('服务未返回候选偏移')
  })
  it('按载荷类型展示独立最优，切换类型或新响应后清旧轨迹并重选最优', async () => {
    const first = [offset(10), offset(20)]
    const second = [offset(100, false), offset(200)]
    const result = { referenceUtc: 'UTC', payloadResults: [
      { payloadType: 'SPACE', best: first[0], allResults: first },
      { payloadType: 'GROUND', best: second[1], allResults: second },
    ] }
    const wrapper = mount(BallisticWindowResults, { props: { result, pointOutput: 1 } })
    await flushPromises()
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('10')
    await wrapper.findAll('[data-test=show-trajectory]')[0].trigger('click')
    expect(wrapper.find('[data-test=trajectory-view]').exists()).toBe(true)
    await setElementSelect(wrapper, '[data-test=payload-group-select]', 1)
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('200')
    expect(wrapper.find('[data-test=trajectory-view]').exists()).toBe(false)
    expect(wrapper.get('[data-test=offset-select]').text()).toContain('200 秒')
    await setElementSelect(wrapper, '[data-test=offset-select]', 0)
    expect(wrapper.find('[data-test=window-empty]').exists()).toBe(true)
    await wrapper.setProps({ result: { referenceUtc: '新UTC', payloadResults: [result.payloadResults[0]] } })
    await flushPromises()
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('10')
    expect(wrapper.get('[data-test=offset-select]').text()).toContain('10 秒')
    expect(wrapper.find('[data-test=result-mode-switch]').exists()).toBe(false)
  })

  it('返回phasePayloadResults时默认展示阶段约束窗口及角色阶段标签，并可切换原始可见窗口对比', async () => {
    const rawOffset = offset(10)
    const phaseOffset = offset(30)
    phaseOffset.payloadType = 'GROUND'
    phaseOffset.visibleDurationSec = 12
    const phaseArc = phaseOffset.visibleSatellites[0].payloadResults[0].targets[0].visibleArcs[0]
    phaseArc.payloadType = 'GROUND'
    phaseArc.cameraRole = 'FINE_TRACKING'
    phaseArc.flightPhases = ['BOOST', 'REENTRY']
    const result = {
      referenceUtc: 'UTC',
      payloadResults: [{ payloadType: 'GROUND', best: rawOffset, allResults: [rawOffset, offset(30, false)] }],
      phasePayloadResults: [{ payloadType: 'GROUND', best: phaseOffset, allResults: [offset(10, false), phaseOffset] }],
    }
    const wrapper = mount(BallisticWindowResults, { props: { result, pointOutput: 1 } })
    await flushPromises()
    expect(wrapper.find('[data-test=result-mode-switch]').exists()).toBe(true)
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('30')
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('12')
    expect(wrapper.text()).toContain('对地精跟')
    expect(wrapper.text()).toContain('助推段 → 再入段')

    await wrapper.findAll('[data-test=show-trajectory]')[0].trigger('click')
    expect(wrapper.find('[data-test=trajectory-view]').exists()).toBe(true)

    wrapper.findComponent('[data-test=result-mode-switch]').vm.$emit('input', 'raw')
    await flushPromises()
    expect(wrapper.find('[data-test=trajectory-view]').exists()).toBe(false)
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('10')
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('4')
  })

  it('阶段约束下该载荷类型全程不可见时给出阶段专属空态，并可切回原始窗口对比', async () => {
    const rawOffset = offset(10)
    const result = {
      referenceUtc: 'UTC',
      payloadResults: [{ payloadType: 'GROUND', best: rawOffset, allResults: [rawOffset] }],
      phasePayloadResults: [{ payloadType: 'GROUND', best: null, allResults: [offset(10, false)] }],
    }
    const wrapper = mount(BallisticWindowResults, { props: { result, pointOutput: 1 } })
    await flushPromises()
    expect(wrapper.find('[data-test=best-summary]').exists()).toBe(false)
    expect(wrapper.get('[data-test=window-empty]').text()).toContain('可切换查看“原始可见窗口”对比')
    wrapper.findComponent('[data-test=result-mode-switch]').vm.$emit('input', 'raw')
    await flushPromises()
    expect(wrapper.find('[data-test=window-empty]').exists()).toBe(false)
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('10')
  })

  it('空间目标结果忽略阶段字段：不显示切换控件并始终使用原结果', async () => {
    // 空间候选带有跳过组合与星历提示字段，弹道夹具没有；这里按空间合同补齐
    const spaceOffset = (n, arcs) => ({ ...offset(n, arcs), skippedPairs: [], totalSkippedPairs: 0, ephemerisWarnings: [] })
    const rawOffset = spaceOffset(10, true)
    const result = {
      referenceUtc: 'UTC',
      payloadResults: [{ payloadType: 'SPACE', best: rawOffset, allResults: [rawOffset] }],
      phasePayloadResults: [{ payloadType: 'SPACE', best: spaceOffset(30, false), allResults: [spaceOffset(30, false)] }],
    }
    const wrapper = mount(BallisticWindowResults, { props: { result, pointOutput: 0, space: true } })
    await flushPromises()
    expect(wrapper.find('[data-test=result-mode-switch]').exists()).toBe(false)
    expect(wrapper.get('[data-test=best-summary]').text()).toContain('10')
  })
})
