import { mount } from '../test/vueTestUtils'
import ElementUI from 'element-ui'
import { describe, expect, it } from 'vitest'
import StandardPayloadEditor from './StandardPayloadEditor.vue'
import { createDefaultPayload } from '../utils/standardPayload'
describe('共用标准载荷编辑器', () => {
  it('弹道紧凑模式末格input立即更新，空间默认仍使用原控件与两段说明', async () => {
    const wrapper = mount(StandardPayloadEditor, {
      props: { modelValue: createDefaultPayload(), compact: true },
      global: { plugins: [ElementUI] },
    })
    const input = wrapper.get('[data-field="elevationMinDeg"] input')
    input.element.value = '-90'
    await input.trigger('input')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ elevationMinDeg: -90 })
    expect(wrapper.find('.ballistic-help').exists()).toBe(true)
    await wrapper.setProps({ compact: false })
    expect(wrapper.findAllComponents({ name: 'ElInputNumber' })).toHaveLength(9)
    expect(wrapper.findAll('.payload-explanation')).toHaveLength(2)
  })
  /** 使用真正 ElementUI 控件，验证清空后派发 null 而非默认 0/NaN。 */
  it('九个数字字段清空为null并展示成对校验与LVLH说明', async () => {
    const wrapper = mount(StandardPayloadEditor, {
      props: { modelValue: createDefaultPayload() },
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.findAllComponents({ name: 'ElInputNumber' })).toHaveLength(9)
    const input = wrapper.get('[data-field="azimuthMinDeg"] input')
    await input.setValue('')
    await input.trigger('change')
    await input.trigger('blur')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toMatchObject({ azimuthMinDeg: null, azimuthMaxDeg: 270 })
    await wrapper.setProps({ modelValue: { ...createDefaultPayload(), azimuthMinDeg: null } })
    expect(wrapper.text()).toContain('方位角上下限必须同时填写或同时留空')
    expect(wrapper.text()).toContain('方位 0° 沿速度方向')
    expect(wrapper.text()).toContain('俯仰正向背离地球')
  })
  // A5/T34：表单提示说明方位左开右闭与跨 0° 环绕窗口；环绕区间合法、归一化后等值拒绝。
  it('展示方位左开右闭与环绕提示并按A5语义展示校验', async () => {
    const wrapper = mount(StandardPayloadEditor, {
      props: { modelValue: createDefaultPayload() },
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.text()).toContain('下限大于上限表示跨 0° 环绕窗口')
    await wrapper.setProps({ modelValue: { ...createDefaultPayload(), azimuthMinDeg: 330, azimuthMaxDeg: 30 } })
    expect(wrapper.find('.payload-validation-errors').exists()).toBe(false)
    await wrapper.setProps({ modelValue: { ...createDefaultPayload(), azimuthMinDeg: 360, azimuthMaxDeg: 0 } })
    expect(wrapper.text()).toContain('归一化后相等')
  })
  it('切换类型事件交由业务包装处理且标准事件不带身份', async () => {
    const wrapper = mount(StandardPayloadEditor, {
      props: { modelValue: createDefaultPayload() },
      global: { plugins: [ElementUI] },
    })
    wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('input', 'GROUND')
    expect(wrapper.emitted('selectType')).toEqual([['GROUND']])
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
  })
  /** 锁定版本仅挂载时写 aria-disabled；从读取/保存状态恢复后必须真正可编辑。 */
  it('加载结束恢复数字框ARIA启用状态并保留大有限数原值', async () => {
    const wrapper = mount(StandardPayloadEditor, {
      props: { modelValue: { ...createDefaultPayload(), maxDistanceKm: 1e20 }, disabled: true },
      global: { plugins: [ElementUI] },
    })
    expect(wrapper.get('[data-field="maxDistanceKm"] input').attributes('aria-disabled')).toBe('true')
    await wrapper.setProps({ disabled: false })
    expect(wrapper.get('[data-field="maxDistanceKm"] input').attributes('aria-disabled')).toBe('false')
    expect(wrapper.get('[data-field="maxDistanceKm"] input').element.value).toBe('100000000000000000000')
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
  })
})
