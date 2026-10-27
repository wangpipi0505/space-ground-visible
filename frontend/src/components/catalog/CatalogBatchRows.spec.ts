import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, describe, expect, it, vi } from 'vitest'
import CatalogBatchRows from './CatalogBatchRows.vue'
import { catalogApi } from '../../api/catalog'

vi.mock('../../api/catalog', async original => ({ ...await original<typeof import('../../api/catalog')>(), catalogApi: { rows: vi.fn() } }))
const wrappers: ReturnType<typeof mount>[] = []
afterEach(() => { wrappers.splice(0).forEach(wrapper => wrapper.unmount()); vi.clearAllMocks() })

/** 真实批次行合同：预览after为null，normalized才是三态补丁；提交后的完整after必须优先。 */
describe('CatalogBatchRows 差异数据来源', () => {
  async function open(after: Record<string, unknown> | null) {
    vi.mocked(catalogApi.rows).mockResolvedValue({ total: 1, pageNumber: 1, pageSize: 50, records: [{
      rowNo: 1, catalogKey: 'C08-TARGET', action: 'UPDATE', status: 'VALID',
      before: { id: '3', name: 'C08原名', comment: 'C08旧备注' },
      normalized: { catalogKey: 'C08-TARGET', comment: null }, after,
      changedFields: ['comment'], clearedFields: ['comment'], errors: [],
    }] })
    const wrapper = mount(CatalogBatchRows, { props: { batchId: 'C08-preview', preview: true },
      global: { plugins: [ElementPlus], stubs: { ElDialog: { template: '<section><slot /></section>' } } } })
    wrappers.push(wrapper); await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '查看第1行差异')!.trigger('click')
    await flushPromises(); return wrapper
  }

  it('uses normalized partial values for a real preview with after:null', async () => {
    const wrapper = await open(null)
    const rows = wrapper.findAll('.catalog-diff tbody tr')
    const states = Object.fromEntries(rows.map(row => [row.find('th').text(), row.find('.catalog-state').text()]))
    expect(states).toMatchObject({ id: '保留', 名称: '保留', 备注: '将清空' })
    expect(rows.find(row => row.find('th').text() === '备注')!.text()).toContain('空值')
  })

  it('uses the persisted full after snapshot in preference to normalized', async () => {
    const wrapper = await open({ id: '3', name: 'C08提交后的完整名称', comment: null })
    expect(wrapper.find('.catalog-diff').text()).toContain('C08提交后的完整名称')
  })
})
