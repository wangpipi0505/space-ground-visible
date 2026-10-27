import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import CatalogDiff from './CatalogDiff.vue'

/** C08真实清空预览回归：未提供字段保留，不能把局部补丁当作完整新对象而误标更新。 */
describe('CatalogDiff 三态展示', () => {
  function states(wrapper: ReturnType<typeof mount>) {
    return Object.fromEntries(wrapper.findAll('tbody tr').map(row => [row.find('th').text(), row.find('.catalog-state').text()]))
  }

  it('keeps missing identity/name/orbit keys when only comment is explicitly cleared', () => {
    const wrapper = mount(CatalogDiff, { props: {
      before: { id: '42', name: 'C08原始名称', semiMajorAxisM: '7278137', comment: 'C08清空旧备注' },
      after: { comment: null }, changedFields: ['comment'], clearedFields: ['comment'],
    } })
    expect(states(wrapper)).toEqual({ id: '保留', 名称: '保留', '半长轴（米）': '保留', 备注: '将清空' })
    expect(wrapper.text()).toContain('C08清空旧备注')
  })

  it('preserves explicit null, zero and false changes while equal values remain unchanged', () => {
    const wrapper = mount(CatalogDiff, { props: {
      before: { nullable: 'old', zero: 1, enabled: true, unchanged: false, sameNull: null },
      after: { nullable: null, zero: 0, enabled: false, unchanged: false, sameNull: null },
      changedFields: ['nullable', 'zero', 'enabled'],
    } })
    expect(states(wrapper)).toEqual({ nullable: '将清空', zero: '更新', enabled: '更新', unchanged: '保留', sameNull: '保留' })
    expect(wrapper.text()).toContain('false')
  })
})
