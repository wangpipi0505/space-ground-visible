import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '../test/vueTestUtils'
import { setElementInput, setElementSelect } from '../test/elementTestHelpers'
import * as http from '../api/ballisticHttp'
import TargetPhaseNotes from './TargetPhaseNotes.vue'

const props = { inputPrefix: 'note-1', targetId: ' T1 ', targetName: '记录一', baseUtc: '2026/12/01 23:59:59.750' }
const input = {
  targetId: ' T1 ', targetName: '记录一', targetType: 'BALLISTIC', baseLaunchUtc: '2026-12-01T23:59:59.750Z',
  boostDurationSec: 1.375, reentryStartSec: 2, minimumAltitudeM: -5.5,
}
const data = {
  schemaVersion: 1, ...input,
  phaseUtc: { boostEndUtc: '2026-12-02T00:00:01.125Z', reentryStartUtc: '2026-12-02T00:00:01.750Z' },
}

function json(body, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json;charset=UTF-8' } })
}

async function fillNotes() {
  const wrapper = mount(TargetPhaseNotes, { props })
  await setElementSelect(wrapper, '[data-test=phase-target-type]', 'BALLISTIC')
  await setElementInput(wrapper, '[data-test=minimumAltitudeM]', '-5.5')
  await setElementInput(wrapper, '[data-test=boostDurationSec]', '1.375')
  await setElementInput(wrapper, '[data-test=reentryStartSec]', '2')
  return wrapper
}

describe('独立阶段注记服务', () => {
  beforeEach(() => {
    vi.spyOn(http, 'saveBallisticBlob').mockImplementation(() => {})
  })
  afterEach(() => {
    vi.restoreAllMocks()
    vi.unstubAllGlobals()
  })

  it('校验只提交输入字段；服务端下载保留附件字节，本地导出与预览字段一致', async () => {
    const fetch = vi.fn().mockResolvedValueOnce(json(data))
    const raw = JSON.stringify(data) + '\n'
    fetch.mockResolvedValueOnce(new Response(raw, { headers: { 'Content-Type': 'application/json' } }))
    vi.stubGlobal('fetch', fetch)
    const wrapper = await fillNotes()
    await wrapper.get('[data-test=validate-phase-notes]').trigger('click')
    await flushPromises()
    expect(JSON.parse(wrapper.get('[data-test=validated-phase-notes]').text())).toEqual(data)
    expect(http.saveBallisticBlob).not.toHaveBeenCalled()
    await wrapper.get('[data-test=export-phase-notes]').trigger('click')
    await flushPromises()
    expect(fetch.mock.calls.map(([url]) => url)).toEqual([
      '/api/v1/ballistic/phase-notes/validate', '/api/v1/ballistic/phase-notes/export',
    ])
    for (const [, options] of fetch.mock.calls) {
      expect(options.method).toBe('POST')
      expect(JSON.parse(options.body)).toEqual(input)
    }
    const [attachment, filename] = http.saveBallisticBlob.mock.calls[0]
    expect(filename).toBe('目标阶段注记.json')
    expect(await attachment.text()).toBe(raw)
    await wrapper.get('[data-test=download-phase-notes]').trigger('click')
    expect(JSON.parse(await http.saveBallisticBlob.mock.calls[1][0].text())).toEqual(data)
    await setElementInput(wrapper, '[data-test=minimumAltitudeM]', '0')
    expect(wrapper.find('[data-test=validated-phase-notes]').exists()).toBe(false)
  })

  it('修改卡片可重新提交，延迟的旧错误不会覆盖新结果；移除卡片后旧下载无效', async () => {
    let resolveOld, resolveRemoved
    const fetch = vi.fn()
      .mockImplementationOnce(() => new Promise((resolve) => { resolveOld = resolve }))
      .mockResolvedValueOnce(json({ ...data, targetName: '新名称' }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveRemoved = resolve }))
    vi.stubGlobal('fetch', fetch)
    const wrapper = await fillNotes()
    await wrapper.get('[data-test=export-phase-notes]').trigger('click')
    expect(wrapper.get('[data-test=validate-phase-notes]').element.disabled).toBe(true)
    await wrapper.setProps({ targetName: '新名称' })
    await wrapper.get('[data-test=validate-phase-notes]').trigger('click')
    await flushPromises()
    resolveOld(json({ error: '过期请求' }, 400))
    await flushPromises()
    expect(wrapper.find('[data-test=phase-service-error]').exists()).toBe(false)
    expect(JSON.parse(wrapper.get('[data-test=validated-phase-notes]').text()).targetName).toBe('新名称')
    await wrapper.get('[data-test=export-phase-notes]').trigger('click')
    wrapper.destroy()
    resolveRemoved(json(data))
    await flushPromises()
    expect(http.saveBallisticBlob).not.toHaveBeenCalled()
  })

  it('展示服务的中文错误，保留输入；未部署时拒绝下载 HTML 响应，恢复后可重试', async () => {
    const fetch = vi.fn()
      .mockResolvedValueOnce(json({ code: 'INVALID_FIELD', error: '字段无效', field: 'targetName' }, 400))
      .mockResolvedValueOnce(new Response('<html>index</html>', { headers: { 'Content-Type': 'text/html' } }))
      .mockResolvedValueOnce(json(data))
    vi.stubGlobal('fetch', fetch)
    const wrapper = await fillNotes()
    const button = wrapper.get('[data-test=export-phase-notes]')
    await button.trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=phase-service-error]').text()).toContain('字段无效')
    await button.trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-test=phase-service-error]').text()).toContain('JSON')
    expect(http.saveBallisticBlob).not.toHaveBeenCalled()
    expect(wrapper.get('input[data-test=minimumAltitudeM]').element.value).toBe('-5.5')
    await button.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-test=phase-service-error]').exists()).toBe(false)
    expect(http.saveBallisticBlob).toHaveBeenCalledTimes(1)
  })

  it('相对秒数按输入文本检查有效毫秒，超精度值不在 Number 转换时被静默舍入', async () => {
    const wrapper = await fillNotes()
    await setElementInput(wrapper, '[data-test=boostDurationSec]', '1.3750000000000001')
    expect(wrapper.get('[data-test=download-phase-notes]').element.disabled).toBe(true)
    await setElementInput(wrapper, '[data-test=boostDurationSec]', '1375000e-6')
    expect(wrapper.get('[data-test=download-phase-notes]').element.disabled).toBe(false)
    expect(wrapper.get('[data-test=boostDurationSec-utc]').element.value).toBe('2026-12-02T00:00:01.125')
  })

  /** 最近一次 change 事件的状态：窗口计算据此决定是否把阶段参数并入 ballistics[i]。 */
  function lastChange(wrapper) {
    const events = wrapper.emitted('change')
    return events[events.length - 1][0]
  }

  it('阶段参数经 change 事件输出：有效值、非法时 value 为 null 并以警示样式提示、清除类型后复位', async () => {
    const wrapper = mount(TargetPhaseNotes, { props })
    expect(lastChange(wrapper)).toEqual({ active: false, error: '', value: null })
    await setElementSelect(wrapper, '[data-test=phase-target-type]', 'BALLISTIC')
    expect(lastChange(wrapper).active).toBe(true)
    expect(lastChange(wrapper).value).toBeNull()
    // 阻断窗口计算的填写错误使用警示样式与 alert 角色，而不是与说明文字相同的灰色
    expect(wrapper.get('[data-test=phase-config-error]').classes()).toContain('ballistic-error')
    expect(wrapper.get('[data-test=phase-config-error]').attributes('role')).toBe('alert')
    expect(wrapper.find('[data-test=phase-notes-error]').exists()).toBe(false)
    await setElementInput(wrapper, '[data-test=minimumAltitudeM]', '-5.5')
    await setElementInput(wrapper, '[data-test=boostDurationSec]', '1.375')
    await setElementInput(wrapper, '[data-test=reentryStartSec]', '0.2')
    expect(wrapper.get('[data-test=phase-config-error]').text()).toContain('再入开始不得早于助推结束')
    await setElementInput(wrapper, '[data-test=reentryStartSec]', '2')
    expect(wrapper.find('[data-test=phase-config-error]').exists()).toBe(false)
    expect(lastChange(wrapper)).toEqual({
      active: true,
      error: '',
      value: { targetType: 'BALLISTIC', boostDurationSec: 1.375, reentryStartSec: 2, minimumAltitudeM: -5.5 },
    })
    // 改目标名称不改变阶段参数值，父组件拼请求时实时读取名称
    await wrapper.setProps({ targetName: '新名称' })
    expect(lastChange(wrapper).value.targetName).toBeUndefined()
    // 高超目标须补齐滑翔起止；切回弹道后请求值不残留滑翔字段
    await setElementSelect(wrapper, '[data-test=phase-target-type]', 'HYPERSONIC')
    expect(lastChange(wrapper).value).toBeNull()
    expect(wrapper.get('[data-test=phase-config-error]').text()).toContain('滑翔开始')
    await setElementInput(wrapper, '[data-test=glideStartSec]', '2')
    await setElementInput(wrapper, '[data-test=glideEndSec]', '2.5')
    await setElementInput(wrapper, '[data-test=reentryStartSec]', '3')
    expect(lastChange(wrapper).value).toEqual({
      targetType: 'HYPERSONIC',
      boostDurationSec: 1.375,
      glideStartSec: 2,
      glideEndSec: 2.5,
      reentryStartSec: 3,
      minimumAltitudeM: -5.5,
    })
    await setElementSelect(wrapper, '[data-test=phase-target-type]', 'BALLISTIC')
    expect(lastChange(wrapper).value).toEqual({
      targetType: 'BALLISTIC',
      boostDurationSec: 1.375,
      reentryStartSec: 3,
      minimumAltitudeM: -5.5,
    })
    await setElementSelect(wrapper, '[data-test=phase-target-type]', '')
    expect(lastChange(wrapper)).toEqual({ active: false, error: '', value: null })
    expect(wrapper.find('[data-test=phase-config-error]').exists()).toBe(false)
  })

  it('缺少目标 ID 或基准发射 UTC 只影响阶段注记导出，不阻断窗口计算参数', async () => {
    const wrapper = mount(TargetPhaseNotes, { props: { ...props, targetId: '', baseUtc: '' } })
    await setElementSelect(wrapper, '[data-test=phase-target-type]', 'BALLISTIC')
    await setElementInput(wrapper, '[data-test=minimumAltitudeM]', '0')
    await setElementInput(wrapper, '[data-test=boostDurationSec]', '1')
    await setElementInput(wrapper, '[data-test=reentryStartSec]', '2')
    expect(lastChange(wrapper)).toEqual({
      active: true,
      error: '',
      value: { targetType: 'BALLISTIC', boostDurationSec: 1, reentryStartSec: 2, minimumAltitudeM: 0 },
    })
    expect(wrapper.find('[data-test=phase-config-error]').exists()).toBe(false)
    expect(wrapper.get('[data-test=phase-notes-error]').classes()).toContain('ballistic-muted')
    expect(wrapper.get('[data-test=phase-notes-error]').attributes('role')).toBe('status')
    expect(wrapper.get('[data-test=download-phase-notes]').element.disabled).toBe(true)
  })

  it('秒数合法但换算年份越界时提示检查基准发射 UTC，而不是误报秒数格式', async () => {
    const wrapper = mount(TargetPhaseNotes, { props: { ...props, baseUtc: '9999/12/31 23:59:59.000' } })
    await setElementSelect(wrapper, '[data-test=phase-target-type]', 'BALLISTIC')
    await setElementInput(wrapper, '[data-test=minimumAltitudeM]', '0')
    await setElementInput(wrapper, '[data-test=boostDurationSec]', '1')
    const error = wrapper.get('[data-test=phase-config-error]').text()
    expect(error).toContain('超出可表示的年份范围')
    expect(error).not.toContain('最多三位小数')
    expect(lastChange(wrapper).value).toBeNull()
    expect(lastChange(wrapper).active).toBe(true)
  })
})
