<script setup lang="ts">
import { onMounted, onBeforeUnmount, computed, reactive, ref, shallowRef } from 'vue'
import { catalogApi, catalogLabels, errorText } from '../../api/catalog'
import type { Capabilities, CatalogItem, CatalogBatch, CatalogType, Change, Exact, Query } from '../../api/catalog'
import { canRollback, displayValue, validReason } from './catalogRules'
import CatalogImportWizard from './CatalogImportWizard.vue'
import CatalogItemDetail from './CatalogItemDetail.vue'
import CatalogBatchRows from './CatalogBatchRows.vue'
import CatalogDiff from './CatalogDiff.vue'
import '../../styles/catalog.css'
const identityLabels: Record<string, string> = { DISABLED: '目录未开放', DEMO_READ_ONLY: '演示只读', DEMO_ANONYMOUS: '演示可写', PRODUCTION_CLOSED: '生产写入关闭' }
const emit = defineEmits<{ changed: []; capabilities: [value: Capabilities | null] }>()
const capabilities = shallowRef<Capabilities | null>(null), error = ref(''), loading = ref(false), entry = ref('SATELLITE')
const items = shallowRef<CatalogItem[]>([]), history = shallowRef<CatalogBatch[]>([]), changes = shallowRef<Change[]>([])
const page = ref(1), total = ref(0), version = ref<Exact>(), showWizard = ref(false)
const item = shallowRef<{ type: CatalogType; data: CatalogItem } | null>(null), selectedBatch = shallowRef<CatalogBatch | null>(null), selectedChange = shallowRef<Change | null>(null), batchCatalogVersion = ref<Exact>()
let itemSaving = false, importBusy = false
const detailError = ref(''), detailBusy = ref(false), rollbackReason = ref(''), rollbackPhrase = ref(''), rollbackOpen = ref(false)
const filters = reactive({ state: 'ACTIVE', keyword: '', source: '', modelType: '', belong: '', catalogType: '', status: '', operatorId: '', catalogKey: '', batchId: '', action: '', from: '', to: '' })
const isItems = computed(() => ['SATELLITE','TARGET','STATION'].includes(entry.value))
let generation = 0, detailGeneration = 0
function timestamps(): Query { return { from: filters.from ? new Date(filters.from).toISOString() : undefined, to: filters.to ? new Date(filters.to).toISOString() : undefined } }
/** 每次切换入口清空页码与无关筛选，完整请求代次避免迟到结果覆盖另一类目录。 */
function navigate(next: string) { if (!closeDetails()) return; entry.value = next; page.value = 1; Object.assign(filters, { keyword: '', catalogType: '', status: '', catalogKey: '', batchId: '', action: '', from: '', to: '', operatorId: '' }); void load() }
async function load(reset = false) {
  if (reset) page.value = 1
  if (!capabilities.value?.readAllowed) return
  const token = ++generation; error.value = ''; loading.value = true
  try {
    const paging = { pageNumber: page.value, pageSize: 50 }
    if (isItems.value) {
      const result = await catalogApi.items(entry.value as CatalogType, { ...paging, state: filters.state, keyword: filters.keyword, source: filters.source, modelType: filters.modelType, belong: filters.belong })
      if (token === generation) { items.value = result.records; total.value = result.total; version.value = result.catalogVersion }
    } else if (entry.value === 'history') {
      const result = await catalogApi.history({ ...paging, catalogType: filters.catalogType, status: filters.status, operatorId: filters.operatorId, ...timestamps() })
      if (token === generation) { history.value = result.records; total.value = result.total }
    } else {
      const result = await catalogApi.changes({ ...paging, catalogType: filters.catalogType, catalogKey: filters.catalogKey, batchId: filters.batchId, action: filters.action, operatorId: filters.operatorId, ...timestamps() })
      if (token === generation) { changes.value = result.records; total.value = result.total }
    }
  } catch(e) { if (token === generation) error.value = errorText(e) }
  finally { if (token === generation) loading.value = false }
}
async function initialize() {
  // 与关闭/导航共用同步锁；不把保存锁改成响应式，避免Element Plus重新渲染时替换详情UID。
  // 能力对象是详情和向导的挂载条件，写入未返回时不得置空而丢失最终changed通知。
  if (itemSaving || importBusy) return
  generation++; capabilities.value = null; emit('capabilities', null); error.value = ''; loading.value = true
  try { capabilities.value = await catalogApi.capabilities(); emit('capabilities', capabilities.value); await load() } catch(e) { error.value = errorText(e) } finally { loading.value = false }
}
function changed() { emit('changed'); void load() }
/** 导航和关闭共同撤销详情请求；详情携带请求时的稳定目录类型，绝不随当前入口改变写入路径。 */
function setItemSaving(value: boolean) { itemSaving = value }
function setImportBusy(value: boolean) { importBusy = value }
/** 采用Element Plus固定关闭回调，保存中不调用done，不通过动态关闭属性重建内容。 */
function beforeItemClose(done: () => void) { if (!itemSaving) done() }
function closeDetails(): boolean {
  // 保存中的子组件必须保留到成功通知发出，避免服务已写入而卸载丢失父级刷新事件。
  if (itemSaving) return false
  detailGeneration++; item.value = null; selectedBatch.value = null; selectedChange.value = null
  detailBusy.value = false; detailError.value = ''
  return true
}
async function openItem(row: CatalogItem) {
  if (!isItems.value) return
  const type = entry.value as CatalogType, token = ++detailGeneration
  detailBusy.value = true; detailError.value = ''
  try {
    const result = await catalogApi.item(type, row.catalogKey)
    if (token === detailGeneration && entry.value === type) item.value = { type, data: result }
  } catch(e) { if (token === detailGeneration) detailError.value = errorText(e) }
  finally { if (token === detailGeneration) detailBusy.value = false }
}
function audit(key: string) { if (!closeDetails()) return; entry.value = 'audit'; filters.catalogKey = key; page.value = 1; void load() }
/** 从当前同类型目录读取版本，绝不以历史筛选页顺序推断最新批次；每次打开详情都重新读取批次版本。 */
async function openBatch(row: CatalogBatch) {
  const token = ++detailGeneration; detailBusy.value = true; detailError.value = ''; rollbackOpen.value = false; batchCatalogVersion.value = undefined
  try {
    const [detail, current] = await Promise.all([catalogApi.getBatch(row.batchId), catalogApi.items(row.catalogType, { state: 'ALL', pageNumber: 1, pageSize: 1 })])
    if(token === detailGeneration) { selectedBatch.value = detail; batchCatalogVersion.value = current.catalogVersion }
  } catch(e) { if (token === detailGeneration) detailError.value = errorText(e) } finally { if (token === detailGeneration) detailBusy.value = false }
}
async function rollback() {
  const original = selectedBatch.value
  if (!original || !canRollback(original, batchCatalogVersion.value) || !capabilities.value?.deleteAllowed || !validReason(rollbackReason.value) || rollbackPhrase.value !== '确认回滚') return
  detailBusy.value = true; detailError.value = ''
  try {
    const inverse = await catalogApi.rollback(original.batchId, { confirmText: rollbackPhrase.value, reason: rollbackReason.value, expectedVersion: original.version, expectedCatalogVersion: batchCatalogVersion.value! })
    changed(); await openBatch(inverse)
  } catch(e) { detailError.value = errorText(e) } finally { detailBusy.value = false }
}
onMounted(initialize)
onBeforeUnmount(() => { generation++; detailGeneration++ })
</script>
<template>
  <section class="catalog-workspace" aria-label="空间目录管理">
    <header class="catalog-heading"><div><h2>目录管理</h2><p>维护规划输入 · 预览差异 · 追溯每次变更</p></div><div class="catalog-actions"><span v-if="capabilities" class="catalog-state">{{ identityLabels[capabilities.identityMode] || '能力未知' }} · {{ capabilities.operatorName || '只读身份' }}</span><button data-test="retry-catalog" class="catalog-button" :disabled="loading" @click="initialize">刷新能力与目录</button><button data-test="new-import" class="catalog-button primary" :disabled="!capabilities?.writeAllowed" @click="showWizard = true">新建导入</button></div></header>
    <p v-if="error" role="alert" class="catalog-error">{{ error }}；请重试读取，当前结果不可视为成功的空目录。</p>
    <p v-if="!loading && capabilities && !capabilities.readAllowed" class="catalog-warning">{{ capabilities.enabled ? '当前身份不允许读取目录，请核对演示服务配置。' : '目录管理未开放，请启用演示目录后刷新能力。' }}</p>
    <template v-if="capabilities?.readAllowed">
      <p v-if="!capabilities.writeAllowed" class="catalog-warning">当前目录为只读模式，导入、编辑、删除和回滚入口已关闭。</p>
      <CatalogImportWizard v-if="showWizard" :capabilities="capabilities" @close="showWizard = false" @changed="changed" @busy="setImportBusy" />
      <nav class="catalog-nav" aria-label="目录分类"><button v-for="(label,type) in catalogLabels" :key="type" class="catalog-button" :aria-current="entry === type ? 'page' : undefined" @click="navigate(type)">{{ label }}目录</button><button class="catalog-button" :aria-current="entry === 'history' ? 'page' : undefined" @click="navigate('history')">导入历史</button><button class="catalog-button" :aria-current="entry === 'audit' ? 'page' : undefined" @click="navigate('audit')">变更审计</button></nav>
      <form class="catalog-filter" @submit.prevent="load(true)">
        <template v-if="isItems"><label>记录状态<select v-model="filters.state"><option value="ACTIVE">有效 ACTIVE</option><option value="DELETED">已删除 DELETED</option><option value="ALL">全部 ALL</option></select></label><label>名称或目录键<input v-model="filters.keyword" aria-label="目录关键词" /></label><label>来源<input v-model="filters.source" /></label><template v-if="entry !== 'STATION'"><label>模型<select v-model="filters.modelType"><option value="">全部</option><option>KEPLER_6</option><option>TLE_SGP4</option></select></label><label v-if="entry === 'TARGET'">目标归属<input v-model="filters.belong" /></label></template></template>
        <template v-else><label>目录类型<select v-model="filters.catalogType"><option value="">全部</option><option v-for="(label,type) in catalogLabels" :key="type" :value="type">{{ label }}</option></select></label><label v-if="entry === 'history'">批次状态<select v-model="filters.status"><option value="">全部</option><option v-for="status in ['UPLOADED','PARSING','PARSED','VALIDATING','VALIDATED','VALIDATION_FAILED','COMMITTING','COMMIT_FAILED','COMMITTED','ROLLED_BACK','SYSTEM']" :key="status">{{ status }}</option></select></label><template v-else><label>目录键<input v-model="filters.catalogKey" /></label><label>批次号<input v-model="filters.batchId" /></label><label>动作<select v-model="filters.action"><option value="">全部</option><option>CREATE</option><option>UPDATE</option><option>DELETE</option><option>RESTORE</option></select></label></template><label>操作人ID<input v-model="filters.operatorId" /></label><label>起始时间（本地）<input v-model="filters.from" type="datetime-local" /></label><label>截止时间（本地）<input v-model="filters.to" type="datetime-local" /></label></template>
        <button class="catalog-button primary" type="submit" :disabled="loading">查询</button>
      </form>
      <p v-if="loading" role="status">正在读取目录…</p><p v-if="detailBusy" role="status">正在读取详情…</p><p v-if="detailError" role="alert" class="catalog-error">{{ detailError }}</p>
      <template v-if="!loading && !error">
        <p v-if="isItems" class="catalog-caption">共 {{ total }} 条 · 当前目录版本 {{ version ?? '未知' }} · 点击查看完整详情与审计</p>
        <div class="catalog-scroll"><table v-if="isItems" class="catalog-table"><thead><tr><th>名称 / 目录键</th><th>模型 / 状态</th><th>标识 / 归属</th><th>历元（UTC）</th><th>来源 / 版本</th><th>操作</th></tr></thead><tbody><tr v-for="row in items" :key="row.catalogKey"><td><strong>{{ row.name }}</strong><small>{{ row.catalogKey }}</small></td><td>{{ row.modelType || '地面站' }}<small :class="row.deleted ? 'catalog-clear' : ''">{{ row.deleted ? '已删除' : '有效' }}</small></td><td>{{ row.noradCatId || row.objectId || row.id }}<small>{{ row.belong || row.country || '—' }}</small></td><td>{{ row.epochTime || '—' }}</td><td>{{ row.source || '—' }}<small>行版本 {{ row.rowVersion }}</small><small>{{ row.sourceBatchId }}</small></td><td><button class="catalog-button" @click="openItem(row)">查看详情</button></td></tr><tr v-if="!items.length"><td colspan="6">目录为空。可调整筛选条件，或在允许写入时导入目录。</td></tr></tbody></table>
        <table v-else-if="entry === 'history'" class="catalog-table"><thead><tr><th>批次 / 文件</th><th>类型 / 格式</th><th>状态 / 版本</th><th>影响行数</th><th>操作人 / 时间</th><th>操作</th></tr></thead><tbody><tr v-for="row in history" :key="row.batchId"><td>{{ row.batchId }}<small>{{ row.fileName || 'SYSTEM 系统变更' }}</small><small v-if="row.rollbackOf">反向批次，源 {{ row.rollbackOf }}</small></td><td>{{ catalogLabels[row.catalogType] }} / {{ row.format }}</td><td>{{ row.status }}<small>批次 {{ row.version }} / 目录 {{ row.committedCatalogVersion ?? '未提交' }}</small></td><td>{{ row.totalRows }}<small>新增 {{ row.insertRows || 0 }} / 更新 {{ row.updateRows || 0 }} / 删除 {{ row.deleteRows || 0 }}</small></td><td>{{ row.operatorName }}<small>{{ row.createdAt }}</small></td><td><button class="catalog-button" @click="openBatch(row)">查看批次与回滚条件</button></td></tr><tr v-if="!history.length"><td colspan="6">没有符合筛选条件的导入批次</td></tr></tbody></table>
        <table v-else class="catalog-table"><thead><tr><th>对象 / 批次</th><th>动作 / 类型</th><th>操作人 / 原因</th><th>时间</th><th>差异</th></tr></thead><tbody><tr v-for="row in changes" :key="String(row.id)"><td>{{ row.catalogKey }}<small>{{ row.batchId }}</small></td><td>{{ row.action }} / {{ catalogLabels[row.catalogType] }}</td><td>{{ row.operatorName }}<small>{{ row.reason }}</small></td><td>{{ row.createdAt }}</td><td><button class="catalog-button" @click="selectedChange = row">查看前后像</button></td></tr><tr v-if="!changes.length"><td colspan="5">没有符合筛选条件的审计记录</td></tr></tbody></table></div>
        <el-pagination v-model:current-page="page" :total="total" :page-size="50" layout="prev, pager, next, total" size="small" @current-change="load()" />
      </template>
    </template>
    <el-dialog class="catalog-dialog" :model-value="!!item" title="目录对象详情" width="min(1000px, 96vw)" append-to-body :before-close="beforeItemClose" @close="closeDetails"><CatalogItemDetail key="catalog-object-detail" v-if="item && capabilities" :item="item.data" :type="item.type" :capabilities="capabilities" @changed="changed" @audit="audit" @busy="setItemSaving" /></el-dialog>
    <el-dialog class="catalog-dialog" :model-value="!!selectedBatch" title="导入批次详情" width="min(1100px, 96vw)" append-to-body @close="closeDetails">
      <template v-if="selectedBatch"><p class="catalog-monospace">{{ selectedBatch.batchId }} · {{ selectedBatch.format }} / {{ selectedBatch.status }} · 批次版本 {{ selectedBatch.version }}</p><p>当前目录版本 {{ batchCatalogVersion ?? '未知' }} · 提交版本 {{ selectedBatch.committedCatalogVersion ?? '尚未提交' }} · 新增 {{ selectedBatch.insertRows || 0 }} / 更新 {{ selectedBatch.updateRows || 0 }} / 删除 {{ selectedBatch.deleteRows || 0 }} / 总行 {{ selectedBatch.totalRows }}</p><p v-if="selectedBatch.rollbackOf">反向批次来源 {{ selectedBatch.rollbackOf }}；只要仍是当前目录最新成功批次，即可再次反向回滚。</p><p v-for="(issue,index) in selectedBatch.issues" :key="index" class="catalog-warning">{{ issue.level }} {{ issue.field }}：{{ issue.message }}</p>
      <p v-if="detailError" role="alert" class="catalog-error">{{ detailError }}</p><div class="catalog-actions"><button class="catalog-button" :disabled="detailBusy" @click="openBatch(selectedBatch)">刷新批次与目录版本</button><button class="catalog-button danger" :disabled="!capabilities?.deleteAllowed || !canRollback(selectedBatch, batchCatalogVersion) || detailBusy" @click="rollbackOpen = true; rollbackReason = ''; rollbackPhrase = ''">回滚当前批次</button></div><p v-if="!canRollback(selectedBatch,batchCatalogVersion)" class="catalog-warning">不可回滚：仅当前同类型目录最新成功批次允许回滚；未提交、已回滚、版本未知或已有后续成功变更均不满足。服务端409仍为权威结果。</p>
      <div v-if="rollbackOpen" class="catalog-form-grid"><p class="catalog-span catalog-warning">将生成反向批次，影响 {{ selectedBatch.totalRows }} 行。原目录版本 {{ batchCatalogVersion }}，请核对以上新增/更新/删除数量。</p><label>回滚原因（10—200字）<textarea v-model="rollbackReason" aria-label="回滚原因" maxlength="200" /></label><label>输入“确认回滚”<input v-model="rollbackPhrase" aria-label="回滚确认文字" /></label><button class="catalog-button danger" :disabled="detailBusy || !validReason(rollbackReason) || rollbackPhrase !== '确认回滚'" @click="rollback">确认回滚并打开反向批次</button></div>
      <details><summary>完整批次元数据与文件摘要</summary><div class="catalog-scroll"><table class="catalog-table"><tbody><tr v-for="(value,key) in selectedBatch" :key="key"><th>{{ key }}</th><td>{{ displayValue(value) }}</td></tr></tbody></table></div></details>
      <CatalogBatchRows :batch-id="selectedBatch.batchId" :revision="selectedBatch.version" /></template>
    </el-dialog>
    <el-dialog class="catalog-dialog" :model-value="!!selectedChange" title="变更审计前后像" width="min(1000px, 96vw)" append-to-body @close="selectedChange = null"><template v-if="selectedChange"><p>{{ selectedChange.action }} · {{ selectedChange.catalogKey }} · {{ selectedChange.operatorName }} · {{ selectedChange.reason }}</p><CatalogDiff :before="selectedChange.before" :after="selectedChange.after" :changed-fields="selectedChange.changedFields" /></template></el-dialog>
  </section>
</template>
