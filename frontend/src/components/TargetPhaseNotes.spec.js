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
})
