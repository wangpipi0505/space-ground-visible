<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { catalogApi, errorText } from '../../api/catalog'
import type { Capabilities, CatalogItem, CatalogType } from '../../api/catalog'
import { buildPatch, displayValue, editableFields, editableValues, fieldLabels, validReason } from './catalogRules'
import CatalogDiff from './CatalogDiff.vue'
const props = defineProps<{ item: CatalogItem; type: CatalogType; capabilities: Capabilities }>()
const emit = defineEmits<{ changed: []; close: []; audit: [key: string]; busy: [value: boolean] }>()
const current = shallowRef(props.item), mode = ref('view'), reason = ref(''), phrase = ref(''), warnings = ref(false), busy = ref(false), error = ref('')
const draft = reactive<Record<string,string>>({})
watch(() => props.item, value => { current.value = value; reset() })
function reset() { mode.value = 'view'; reason.value = ''; phrase.value = ''; warnings.value = false; error.value = ''; Object.assign(draft, editableValues(current.value, props.type)) }
reset()
const patch = computed(() => buildPatch(current.value, draft, props.type))
const fields = computed(() => editableFields(current.value, props.type))
const ready = computed(() => validReason(reason.value) && !busy.value && (mode.value !== 'delete' || phrase.value === '确认删除') && (mode.value !== 'edit' || Object.keys(patch.value).length > 0))
/** expectedRowVersion只使用最近一次服务响应；冲突不覆盖，必须重新读详情并人工重新填写原因。 */
async function save() {
  if (!ready.value) return
  busy.value = true; emit('busy', true); error.value = ''
  try {
    const item = current.value
    if (mode.value === 'edit' && props.capabilities.writeAllowed) current.value = await catalogApi.edit(props.type, item.catalogKey, { patch: patch.value, expectedRowVersion: item.rowVersion, reason: reason.value, allowWarnings: warnings.value })
    else if (mode.value === 'delete' && props.capabilities.deleteAllowed) current.value = await catalogApi.remove(props.type, item.catalogKey, { confirmText: phrase.value, reason: reason.value, expectedRowVersion: item.rowVersion })
    else if (mode.value === 'restore' && props.capabilities.deleteAllowed) current.value = await catalogApi.restore(props.type, item.catalogKey, { reason: reason.value, expectedRowVersion: item.rowVersion })
    else return
    reset(); emit('changed')
  } catch(e) { error.value = errorText(e) }
  finally { busy.value = false; emit('busy', false) }
}
/** 写响应丢失后以服务重读为准；只对本次观察到的新行版本/删除状态通知，重复重读同一状态不重复刷新。 */
async function reload() {
  busy.value = true; emit('busy', true)
  try {
    const previous = current.value, latest = await catalogApi.item(props.type, previous.catalogKey)
    current.value = latest; reset()
    if (String(previous.rowVersion) !== String(latest.rowVersion) || !!previous.deleted !== !!latest.deleted) emit('changed')
  } catch(e) { error.value = errorText(e) }
  finally { busy.value = false; emit('busy', false) }
}
</script>
<template>
  <section aria-label="目录对象详情">
    <h3>{{ current.name }} <span v-if="current.deleted" class="catalog-clear">已软删除，从规划目录隐藏</span></h3>
    <p class="catalog-monospace">{{ current.catalogKey }} · ID {{ current.id }} · 行版本 {{ current.rowVersion }} · 目录版本 {{ current.catalogVersion }}</p>
    <div class="catalog-actions"><button class="catalog-button" :disabled="busy" @click="emit('audit', current.catalogKey)">查看该对象审计</button><button class="catalog-button" :disabled="busy" @click="reload">重新读取详情</button><button v-if="!current.deleted" class="catalog-button" :disabled="!capabilities.writeAllowed || busy" @click="mode = 'edit'">编辑对象</button><button v-if="!current.deleted" class="catalog-button danger" :disabled="!capabilities.deleteAllowed || busy" @click="mode = 'delete'">软删除</button><button v-if="current.deleted" class="catalog-button" :disabled="!capabilities.deleteAllowed || busy" @click="mode = 'restore'">恢复对象</button></div>
    <p v-if="error" class="catalog-error" role="alert">{{ error }}；冲突时重新读取详情核对后再编辑，不强制覆盖。</p>
    <div v-if="mode === 'view'" class="catalog-scroll"><table class="catalog-table"><tbody><tr v-for="(value,key) in current" :key="key"><th>{{ fieldLabels[String(key)] || key }}</th><td>{{ displayValue(value) }}</td></tr></tbody></table></div>
    <template v-else>
      <p class="catalog-caption">保存期间请等待完成后再关闭或切换目录。</p>
      <p v-if="mode === 'delete'" class="catalog-warning">删除后将从规划目录中隐藏。已提交任务仍使用其冻结快照；可在已删除目录中恢复。</p>
      <p v-if="mode === 'restore'">恢复后重新进入规划目录；只需填写原因。</p>
      <template v-if="mode === 'edit'"><p>仅发送实际改变字段。留空表示显式清空；catalogKey、ID、版本、模型与载荷为只读。半长轴输入单位为公里，详情显示单位为米。</p><div class="catalog-form-grid"><label v-for="field in fields" :key="field">{{ fieldLabels[field] || field }}<textarea v-if="['firstOrbit','secondOrbit','comment'].includes(field)" v-model="draft[field]" :aria-label="fieldLabels[field] || field" /><input v-else v-model="draft[field]" :aria-label="fieldLabels[field] || field" /></label></div>
      <h4>本次补丁（未改变字段保留）</h4><CatalogDiff :before="Object.fromEntries(Object.keys(patch).map(key => [key, editableValues(current, type)[key]]))" :after="patch" :changed-fields="Object.keys(patch)" :cleared-fields="Object.keys(patch).filter(key => patch[key] === null)" /></template>
      <div class="catalog-form-grid"><label>变更原因（10—200字）<textarea v-model="reason" aria-label="对象变更原因" maxlength="200" /></label><label v-if="mode === 'delete'">输入“确认删除”<input v-model="phrase" aria-label="删除确认文字" /></label><label v-if="mode === 'edit'" class="catalog-check"><input v-model="warnings" type="checkbox" />明确认可已阅读的服务校验WARN（遇到422先核对问题再勾选）</label></div>
      <footer class="catalog-footer"><button class="catalog-button" :disabled="busy" @click="reset">取消编辑</button><button class="catalog-button primary" :disabled="!ready" @click="save">{{ busy ? '保存中…' : mode === 'delete' ? '确认软删除' : mode === 'restore' ? '确认恢复' : '保存更改' }}</button></footer>
    </template>
  </section>
</template>
