<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { catalogApi, errorText } from '../../api/catalog'
import type { ImportRow } from '../../api/catalog'
import CatalogDiff from './CatalogDiff.vue'
import { displayValue } from './catalogRules'
const props = defineProps<{ batchId: string; revision?: string | number; preview?: boolean }>()
const rows = shallowRef<ImportRow[]>([]), selected = shallowRef<ImportRow | null>(null)
const page = ref(1), total = ref(0), status = ref(''), keyword = ref(''), loading = ref(false), error = ref('')
let request = 0
/** 行错误独立分页，始终从服务读取完整错误；请求代次防止批次/条件切换的迟到响应混入。 */
async function load(reset = false) {
  if (reset) page.value = 1
  const token = ++request; error.value = ''; loading.value = true
  try {
    const result = await catalogApi.rows(props.batchId, { pageNumber: page.value, pageSize: 50, status: props.preview ? '' : status.value, keyword: keyword.value })
    if (token === request) { rows.value = result.records; total.value = result.total }
  } catch(e) { if(token === request) error.value = errorText(e) }
  finally { if(token === request) loading.value = false }
}
watch(() => [props.batchId, props.revision, props.preview], () => { selected.value = null; void load(true) }, { immediate: true })
onBeforeUnmount(() => { request++ })
</script>
<template>
  <section aria-label="导入行预览">
    <div class="catalog-actions"><strong>{{ preview ? '前50行解析预览' : '行校验与差异' }}</strong><template v-if="!preview"><label>行状态 <select v-model="status" aria-label="行状态"><option value="">全部</option><option>VALID</option><option>WARN</option><option>ERROR</option></select></label><input v-model="keyword" aria-label="行关键词" placeholder="行关键词或目录键" /><button class="catalog-button" @click="load(true)">筛选行</button></template><button class="catalog-button" @click="catalogApi.errors(batchId).catch(e => error = errorText(e))">下载完整错误报告</button></div>
    <p v-if="error" class="catalog-error" role="alert">{{ error }} <button @click="load()">重试读取</button></p>
    <p v-if="loading" role="status">正在读取导入行…</p>
    <div v-else-if="!error" class="catalog-scroll"><table class="catalog-table"><thead><tr><th>行号 / 键</th><th>动作 / 校验</th><th>问题与将清空字段</th><th>差异</th></tr></thead><tbody><tr v-for="row in rows" :key="row.rowNo"><td>{{ row.rowNo }}<small>{{ row.catalogKey }}</small></td><td>{{ row.action }} / {{ row.status }}</td><td><p v-for="(issue,index) in row.errors" :key="index" :class="issue.level === 'ERROR' ? 'catalog-error' : ''">{{ issue.level }} {{ issue.field }}：{{ issue.message }}</p><p v-for="field in row.clearedFields" :key="field" class="catalog-clear">第{{ row.rowNo }}行将清空 {{ field }}，原值：{{ displayValue(row.before?.[field]) }}</p></td><td><button class="catalog-button" @click="selected = row">查看第{{ row.rowNo }}行差异</button></td></tr><tr v-if="!rows.length"><td colspan="4">没有符合条件的导入行</td></tr></tbody></table></div>
    <el-pagination v-if="!preview && !error" v-model:current-page="page" :total="total" :page-size="50" layout="prev, pager, next, total" size="small" @current-change="load()" />
    <el-dialog class="catalog-dialog" :model-value="!!selected" title="导入行字段差异" width="min(960px, 96vw)" append-to-body @close="selected = null">
      <!-- 预览的after尚未持久化，以normalized局部补丁展示三态；提交后完整after优先，始终不补发字段。 -->
      <template v-if="selected"><p>第{{ selected.rowNo }}行 · {{ selected.catalogKey }} · {{ selected.action }} · {{ selected.status }}</p><CatalogDiff :before="selected.before" :after="selected.after ?? selected.normalized" :changed-fields="selected.changedFields" :cleared-fields="selected.clearedFields" />
      <details><summary>查看原文件字段 raw</summary><pre>{{ JSON.stringify(selected.raw, null, 2) }}</pre></details><details><summary>查看标准字段 normalized</summary><pre>{{ JSON.stringify(selected.normalized, null, 2) }}</pre></details></template>
    </el-dialog>
  </section>
</template>
