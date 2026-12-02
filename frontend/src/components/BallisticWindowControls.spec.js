import { flushPromises, mount } from '../test/vueTestUtils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import BallisticWindowControls from './BallisticWindowControls.vue'
import { setElementInput, setElementSelect } from '../test/elementTestHelpers'
import { applyReferenceOrbit } from '../utils/ballisticWindow'
import { createDefaultPayload } from '../utils/standardPayload'
import '../test/installElementUI'
/** 组件真实事件→HTTP封装→结果：失败换文件不得沿用旧成功引用，输入错误不得发送计算。 */
describe('T22 单一草稿文件与计算状态', () => {
  afterEach(() => vi.unstubAllGlobals())
  const satellites = [
    {
      satelliteId: 'S1',
      name: '星甲',
      ...applyReferenceOrbit(),
      payloads: [{ payloadId: 'P1', payloadName: '甲', ...createDefaultPayload() }],
    },
  ]
  it('固定操作栏显示草稿载荷计数并提供真实载荷编辑入口', async () => {
    const wrapper = mount(BallisticWindowControls, { props: { satellites } })
    expect(wrapper.get('.ballistic-compute-bar').text()).toContain('1 颗卫星 · 1 个载荷 · 1 个目标')
    await wrapper.get('[data-test=open-payload-settings]').trigger('click')
    expect(wrapper.emitted('editPayloads')).toEqual([[]])
  })
  it('阶段参数按目标独立，UTC跨日双向换算与下载一致，选择类型时随窗口请求提交且清空后恢复原字段', async () => {
    const fetchMock = vi.fn((url) => Promise.resolve(
      url.includes('/preview')
        ? new Response(JSON.stringify({
            header: ['YYYY', 'MM', 'dd', 'HH', 'mm', 'ss.SSS'],
            rows: [['2026', '7', '1', '7', '57', '0.25']], totalRows: 1, page: 1, limit: 50, metadata: {},
          }))
        : new Response('{"referenceUtc":"UTC","payloadResults":[]}'),
    ))
    vi.stubGlobal('fetch', fetchMock)
    const createUrl = vi.fn(() => 'blob:phase-notes')
    vi.stubGlobal('URL', class extends URL {
      static createObjectURL = createUrl
      static revokeObjectURL() {}
    })
    const anchorClick = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    try {
      const wrapper = mount(BallisticWindowControls, { props: { satellites } })
      await setElementInput(wrapper, '[data-test=default-base-utc]', '2026/12/01 23:59:59.750')
      const notes = wrapper.get('[data-test=target-phase-notes]')
      await setElementSelect(notes, '[data-test=phase-target-type]', 'HYPERSONIC')
      await setElementInput(notes, '[data-test=boostDurationSec]', '0.5')
      expect(notes.get('input[data-test=boostDurationSec-utc]').element.value).toBe('2026-12-02T00:00:00.250')
      await setElementInput(notes, '[data-test=glideStartSec-utc]', '2026-12-02T00:00:01.125')
      expect(notes.get('input[data-test=glideStartSec]').element.value).toBe('1.375')
      await setElementInput(notes, '[data-test=glideEndSec]', '2')
      await setElementInput(notes, '[data-test=reentryStartSec]', '3')
      await setElementInput(notes, '[data-test=minimumAltitudeM]', '0')
      vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] })
      try {
        await notes.get('[data-test=download-phase-notes]').trigger('click')
        vi.advanceTimersByTime(1000)
      } finally {
        vi.useRealTimers()
      }
      const [blob] = createUrl.mock.calls[0]
      expect(JSON.parse(await blob.text())).toEqual({
        schemaVersion: 1,
        targetId: 'TGT-1',
        targetName: '目标1',
        targetType: 'HYPERSONIC',
        baseLaunchUtc: '2026-12-01T23:59:59.750Z',
        boostDurationSec: 0.5,
        glideStartSec: 1.375,
        glideEndSec: 2,
        reentryStartSec: 3,
        minimumAltitudeM: 0,
        phaseUtc: {
          boostEndUtc: '2026-12-02T00:00:00.250Z',
          glideStartUtc: '2026-12-02T00:00:01.125Z',
          glideEndUtc: '2026-12-02T00:00:01.750Z',
          reentryStartUtc: '2026-12-02T00:00:02.750Z',
        },
      })
      await setElementInput(notes, '[data-test=reentryStartSec]', '1.5')
      expect(notes.get('[data-test=download-phase-notes]').element.disabled).toBe(true)
      expect(notes.text()).toContain('再入开始不得早于滑翔结束')
      await setElementSelect(notes, '[data-test=phase-target-type]', 'BALLISTIC')
      expect(notes.find('[data-test=glideStartSec]').exists()).toBe(false)
      await setElementInput(wrapper, '[data-test=target-base-utc]', '2026-12-01 23:59:58')
      expect(notes.get('input[data-test=boostDurationSec-utc]').element.value).toBe('2026-12-01T23:59:58.500')

      await setElementSelect(wrapper, '[data-test=window-source]', 'remote')
      await wrapper.get('.ballistic-target input[placeholder="https://host/path/trajectory.csv"]').setValue('https://example.invalid/record.csv')
      await wrapper.get('.ballistic-target .remote-import').trigger('click')
      await wrapper.findAll('button').find((button) => button.text() === '新增目标').trigger('click')
      const second = wrapper.get('[data-target-id=TGT-2]')
      expect(second.find('[data-test=boostDurationSec]').exists()).toBe(false)
      await second.findAll('button').find((button) => button.text() === '删除目标').trigger('click')
      await wrapper.get('[data-test=compute-window]').trigger('click')
      await flushPromises()
      const [, fetchOptions] = fetchMock.mock.calls[0]
      expect(JSON.parse(fetchOptions.body).ballistics).toEqual([{
        targetId: 'TGT-1',
        targetName: '目标1',
        csvPath: 'https://example.invalid/record.csv',
        baseLaunchUTC: '2026-12-01 23:59:58',
        targetType: 'BALLISTIC',
        boostDurationSec: 0.5,
        reentryStartSec: 1.5,
        minimumAltitudeM: 0,
      }])
      // 非法阶段顺序应阻止发送计算请求；清空目标类型后恢复原无阶段字段请求
      await setElementInput(notes, '[data-test=reentryStartSec]', '0.2')
      // 提交成功后再把阶段参数改非法：请求体虽回到与未启用阶段时相同，仍须提示结果已过期并保留上次结果
      expect(wrapper.text()).toContain('参数已修改，当前仍显示上次计算结果')
      expect(wrapper.find('[data-test=window-success]').exists()).toBe(true)
      await wrapper.get('[data-test=compute-window]').trigger('click')
      await flushPromises()
      expect(fetchMock).toHaveBeenCalledTimes(1)
      expect(wrapper.text()).toContain('再入开始不得早于助推结束')
      await setElementSelect(notes, '[data-test=phase-target-type]', '')
      await wrapper.get('[data-test=compute-window]').trigger('click')
      await flushPromises()
      expect(JSON.parse(fetchMock.mock.calls[1][1].body).ballistics).toEqual([{
        targetId: 'TGT-1',
        targetName: '目标1',
        csvPath: 'https://example.invalid/record.csv',
        baseLaunchUTC: '2026-12-01 23:59:58',
      }])
      await wrapper.setProps({ generatedResults: [{
        targetId: 'SIM-2',
        targetName: '生成记录2',
        reference: { fileId: 'generated-2', originalName: '记录.csv', serverPath: '/record.csv', sizeBytes: 10 },
      }] })
      await setElementSelect(wrapper, '[data-test=window-source]', 'generated')
      await setElementSelect(wrapper, '[data-test=generated-result-select]', 'generated-2')
      expect(wrapper.find('[data-target-id=SIM-2] [data-test=boostDurationSec]').exists()).toBe(false)
      await setElementInput(wrapper, '[data-test=default-base-utc]', '')
      const generated = wrapper.get('[data-target-id=SIM-2] [data-test=target-phase-notes]')
      await setElementSelect(generated, '[data-test=phase-target-type]', 'BALLISTIC')
      await setElementInput(generated, '[data-test=boostDurationSec]', '1')
      expect(generated.get('[data-test=boostDurationSec-utc]').element.value).toBe('2026-07-01T07:57:01.250')
    } finally {
      anchorClick.mockRestore()
    }
  })
  it('T24 显式选择真实登记结果、Windows精确来源、UTC沿文件，注销后禁止旧成功回退', async () => {
    const reference = {
      fileId: 'generated-1',
      originalName: '模拟.csv',
      serverPath: 'G:\\服务运行根\\模拟.csv',
      sizeBytes: 561736,
      contentType: 'text/csv',
    }
    const generatedResults = [{ targetId: 'SIM-001', targetName: '默认模拟/SIM-001', reference }]
    const fetchMock = vi
      .fn()
      .mockImplementation((url) =>
        Promise.resolve(
          url.includes('/preview')
            ? new Response('{"header":["原头"],"rows":[["原值"]],"page":1,"limit":50,"totalRows":2576,"metadata":{}}')
            : new Response('{"referenceUtc":"2026-06-04 04:00:00.000","payloadResults":[]}'),
        ),
      )
    vi.stubGlobal('fetch', fetchMock)
    const wrapper = mount(BallisticWindowControls, { props: { satellites, generatedResults } })
    await setElementSelect(wrapper, '[data-test=window-source]', 'generated')
    await setElementSelect(wrapper, '[data-test=generated-result-select]', 'generated-1')
    await flushPromises()
    expect(wrapper.text()).toContain('模拟.csv')
    await wrapper.get('[data-test=compute-window]').trigger('click')
    await flushPromises()
    const body = JSON.parse(String(fetchMock.mock.calls.find(([url]) => String(url).endsWith('/search'))[1].body))
    expect(body.ballistics[0]).toEqual({
      targetId: 'SIM-001',
      targetName: '默认模拟/SIM-001',
      csvPath: reference.serverPath,
    })
    expect(body.satellites[0].payloads[0].payloadId).toBe('P1')
    expect(wrapper.find('[data-test=window-success]').exists()).toBe(true)
    await wrapper.setProps({ generatedResults: [] })
    await flushPromises()
    const before = fetchMock.mock.calls.length
    await wrapper.get('[data-test=compute-window]').trigger('click')
    expect(fetchMock.mock.calls).toHaveLength(before)
    expect(wrapper.find('[data-test=window-success]').exists()).toBe(false)
    expect(wrapper.text()).toContain('已失效')
  })
  it('原生选择上传/预览后提交同一载荷UTC，计算失败清旧结果，替换失败清文件引用', async () => {
    let failUpload = false
    let failCompute = false
    const fetchMock = vi.fn().mockImplementation((url) => {
      if (url.endsWith('/files'))
        return Promise.resolve(
          failUpload
            ? new Response('{"error":"扩展名无效"}', { status: 400 })
            : new Response(
                JSON.stringify({
                  fileId: 'f1',
                  originalName: '原.csv',
                  sizeBytes: 4,
                  contentType: 'text/csv',
                  serverPath: 'G:\\自定义运行根\\登记文件.csv',
                }),
                { status: 201 },
              ),
        )
      if (url.includes('/preview'))
        return Promise.resolve(
          new Response(
            '{"fileId":"f1","header":["原表头"],"rows":[["原值"]],"totalRows":1,"page":1,"limit":50,"metadata":{}}',
          ),
        )
      return Promise.resolve(
        failCompute
          ? new Response('{"error":"原服务拒绝文件"}', { status: 400 })
          : new Response(
              '{"referenceUtc":"UTC","payloadResults":[]}',
            ),
      )
    })
    vi.stubGlobal('fetch', fetchMock)
    const wrapper = mount(BallisticWindowControls, { props: { satellites } })
    const input = wrapper.get('input[type=file]')
    Object.defineProperty(input.element, 'files', { configurable: true, value: [new File(['abcd'], '原.csv')] })
    await input.trigger('change')
    await flushPromises()
    expect(wrapper.text()).toContain('原表头')
    await wrapper.get('[data-test=compute-window]').trigger('click')
    await flushPromises()
    const body = JSON.parse(String(fetchMock.mock.calls.find(([url]) => String(url).endsWith('/search'))[1].body))
    expect(body.ballistics[0].csvPath).toBe('G:\\自定义运行根\\登记文件.csv')
    expect(body.satellites[0].payloads[0].payloadId).toBe('P1')
    expect(body.satellites[0].epochUtc).toBe('2026/07/01 10:00:00.000')
    expect(wrapper.find('[data-test=window-success]').exists()).toBe(true)
    failCompute = true
    await wrapper.get('[data-test=compute-window]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('原服务拒绝文件')
    expect(wrapper.find('[data-test=window-success]').exists()).toBe(false)
    failUpload = true
    await input.trigger('change')
    await flushPromises()
    expect(wrapper.text()).toContain('扩展名无效')
    const before = fetchMock.mock.calls.length
    await wrapper.get('[data-test=compute-window]').trigger('click')
    expect(fetchMock.mock.calls).toHaveLength(before)
    expect(wrapper.text()).toContain('请成功上传文件')
  })
})
