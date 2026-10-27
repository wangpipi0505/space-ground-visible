import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it } from 'vitest'
import TaskResultDetailDrawer from './TaskResultDetailDrawer.vue'

describe('TaskResultDetailDrawer', () => {
  /** 历史记录只能按服务端冻结标志提示，缺字段的旧服务响应必须明确降级。 */
  function snapshotDetail(metadata: Record<string, unknown>) {
    return mount(TaskResultDetailDrawer, {
      props: { visible: true, loading: false, formatTime: () => '—', detail: {
        id: '2114864694660472834', taskId: 'C08-history', taskType: 'VISIBILITY', status: 'SUCCEEDED', ...metadata,
      } },
      global: { plugins: [ElementPlus], stubs: { ElDrawer: { template: '<section><slot /></section>' } } },
    })
  }

  it('shows frozen schema and catalog versions without expanding the large snapshot JSON', () => {
    const wrapper = snapshotDetail({ catalogSnapshotAvailable: true, snapshotSchemaVersion: '1.0',
      catalogVersions: { SATELLITE: 3, TARGET: 1 }, catalogSnapshotJson: '{"large":"C08_DO_NOT_EXPAND"}' })
    expect(wrapper.text()).toContain('目录输入已冻结')
    expect(wrapper.text()).toContain('schema 1.0')
    expect(wrapper.text()).toContain('SATELLITE: 3')
    expect(wrapper.text()).toContain('TARGET: 1')
    expect(wrapper.text()).not.toContain('C08_DO_NOT_EXPAND')
  })

  it.each([false, undefined])('marks unavailable or missing snapshot metadata as not reproducible (%s)', (available) => {
    const wrapper = snapshotDetail(available === undefined ? {} : { catalogSnapshotAvailable: available })
    expect(wrapper.text()).toContain('无完整目录快照，不能按历史目录重算')
    expect(wrapper.text()).not.toContain('目录输入已冻结')
  })

  it('shows the persisted full skipped-pair list separately from result JSON', () => {
    const wrapper = mount(TaskResultDetailDrawer, {
      props: {
        visible: true,
        loading: false,
        formatTime: (time?: string | null) => time ?? '—',
        detail: {
          id: '1',
          taskId: 'task-1',
          taskType: 'VISIBILITY',
          status: 'SUCCEEDED',
          totalPairs: 2,
          completedPairs: 2,
          skippedPairsJson: '[{"targetId":"21137","stage":"PRECHECK"}]',
        },
      },
      global: {
        plugins: [ElementPlus],
        // 抽屉生产环境会 Teleport 到 body；此处保留插槽，专注验证明细内容本身。
        stubs: { ElDrawer: { template: '<section><slot /></section>' } },
      },
    })

    expect(wrapper.find('[data-test="task-result-skipped-pairs-json"]').text())
      .toContain('21137')
  })
})
