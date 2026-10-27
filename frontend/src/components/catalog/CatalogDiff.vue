<script setup lang="ts">
import { computed } from 'vue'
import type { Snapshot } from '../../api/catalog'
import { displayValue, fieldLabels } from './catalogRules'
const props = defineProps<{ before?: Snapshot | null; after?: Snapshot | null; changedFields?: string[]; clearedFields?: string[] }>()
/** 用真实键集合展示差异，未提供与null分开；服务标明的清空字段优先显示危险语义。 */
const fields = computed(() => [...new Set([...Object.keys(props.before || {}), ...Object.keys(props.after || {}), ...(props.changedFields || []), ...(props.clearedFields || [])])])
function state(field: string): string {
  // 预览after可能只是三态补丁：缺键表示保留，必须先于值差异判定，不能把undefined当作清空或更新。
  if (!props.after || !Object.prototype.hasOwnProperty.call(props.after, field)) return '保留'
  if (props.clearedFields?.includes(field) || (props.changedFields?.includes(field) && props.after?.[field] === null)) return '将清空'
  if (props.changedFields?.includes(field) || JSON.stringify(props.before?.[field]) !== JSON.stringify(props.after?.[field])) return '更新'
  return '保留'
}
</script>
<template>
  <div class="catalog-scroll"><table class="catalog-table catalog-diff"><thead><tr><th>字段</th><th>变更</th><th>原值</th><th>变更后</th></tr></thead><tbody>
    <tr v-for="field in fields" :key="field" :class="{ 'catalog-clear': state(field) === '将清空' }"><th>{{ fieldLabels[field] || field }}</th><td><span class="catalog-state">{{ state(field) }}</span></td><td>{{ displayValue(before?.[field]) }}</td><td>{{ displayValue(after?.[field]) }}</td></tr>
  </tbody></table></div>
</template>
