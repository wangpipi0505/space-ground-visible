<script setup lang="ts">
import { computed, watch } from 'vue'
import type { Capabilities } from '../../api/catalog'
import { catalogApi, catalogLabels } from '../../api/catalog'
import { useCatalogImport } from './useCatalogImport'
import CatalogBatchRows from './CatalogBatchRows.vue'
const props = defineProps<{ capabilities: Capabilities }>()
const emit = defineEmits<{ changed: []; close: []; busy: [value: boolean] }>()
const { options, file, batch, step, busy, error, confirmation, ready, start, resume, revalidate, submit, invalidate } = useCatalogImport(catalogApi, () => emit('changed'))
// 在请求启动的同一调用栈通知父级，能力刷新不能在异步渲染前卸载当前会话。
watch(busy, value => emit('busy', value), { flush: 'sync' })
const running = computed(() => batch.value && ['UPLOADED','PARSING','PARSED','VALIDATING'].includes(batch.value.status))
const stats = computed(() => batch.value ? [['总行',batch.value.totalRows],['有效',batch.value.validRows || 0],['错误',batch.value.errorRows],['警告',batch.value.warnRows],['新增',batch.value.insertRows || 0],['更新',batch.value.updateRows || 0],['保留',batch.value.unchangedRows || 0],['删除',batch.value.deleteRows || 0]] : [])
/** 浏览器只检查文件字节上限，不改原始内容；最终文件签名、列名、行数由服务校验。 */
function choose(event: Event) {
  const chosen = (event.target as HTMLInputElement).files?.[0]
  if (chosen && chosen.size > props.capabilities.maxFileSizeBytes) { file.value = null; error.value = `文件超过${props.capabilities.maxFileSizeBytes}字节上限`; return }
  file.value = chosen || null
}
</script>
<template>
  <section class="catalog-wizard" aria-label="目录导入向导">
    <div class="catalog-actions"><h3>导入目录</h3><button class="catalog-button" :disabled="busy" @click="emit('close')">关闭向导</button></div>
    <nav class="catalog-steps" aria-label="导入步骤"><span v-for="(label,index) in ['选择类型与文件','解析预览','校验结果','确认提交']" :key="label" class="catalog-step" :aria-current="step === index ? 'step' : undefined">{{ index+1 }} · {{ label }}</span></nav>
    <p v-if="error" class="catalog-error" role="alert">{{ error }}<span v-if="batch">；可重新读取批次、重新校验或新建导入，不提供强制覆盖。</span></p>
    <div v-show="step === 0" class="catalog-form-grid">
      <label>目录类型<select v-model="options.catalogType" aria-label="导入目录类型"><option v-for="(label,type) in catalogLabels" :key="type" :value="type">{{ label }}</option></select></label>
      <label>文件格式<select v-model="options.format" aria-label="文件格式"><option>TLE</option><option>CSV</option><option>JSON</option><option value="EXCEL">Excel</option></select></label>
      <label>导入模式<select v-model="options.mode" aria-label="导入模式"><option value="UPSERT">新增或更新 UPSERT</option><option value="UPDATE_ONLY">仅更新 UPDATE_ONLY</option></select></label>
      <label>目标默认归属 defaultBelong<input v-model="options.defaultBelong" aria-label="目标默认归属" /></label>
      <label>来源说明<input v-model="options.sourceNote" aria-label="导入来源说明" maxlength="500" /></label>
      <label>原文件（最多20MiB / 20000行）<input type="file" aria-label="选择目录文件" accept=".tle,.txt,.csv,.json,.xlsx" @change="choose" /><span v-if="file">{{ file.name }} · {{ file.size }} 字节</span></label>
      <p class="catalog-span">TLE defaultBelong 仅新建目标需要；更新目标可以留空，保留已有归属。CSV / Excel 按模板中的精确表头映射；未知列请下载模板，在原文件中修正后重新选择。页面不会改写已上传原文件，SHA与审计保持一致。</p>
      <details class="catalog-span"><summary>字段与模板说明</summary><p>catalogKey 为稳定键；name 为名称；modelType 为 TLE_SGP4 或 KEPLER_6。TLE 使用 firstOrbit / secondOrbit 两行；KEPLER 使用 epochTime、semiMajorAxisKm（公里）、eccentricity、inclinationDeg、raanDeg、argPeriapsisDeg、meanAnomalyDeg。地面站使用 longitudeDeg、latitudeDeg、heightM、minElevationDeg、maxElevationDeg。目标另有 belong。</p><p>省略字段/整列保留；JSON null 或 CSV / Excel 已提供列中的空白单元格表示显式清空。可选元数据 country、weightKg、launchDate、rcsSize、comment。下载CSV/Excel模板核对全部表头，不支持任意别名。</p></details>
      <div class="catalog-actions catalog-span"><button class="catalog-button" :disabled="!capabilities.readAllowed" @click="catalogApi.template(options.catalogType, 'CSV').catch(e => error = String(e))">下载CSV模板</button><button class="catalog-button" :disabled="!capabilities.readAllowed" @click="catalogApi.template(options.catalogType, 'EXCEL').catch(e => error = String(e))">下载Excel模板</button></div>
    </div>
    <template v-if="batch && step > 0">
      <div class="catalog-batch-summary"><strong>{{ batch.batchId }}</strong><span>{{ batch.status }} · 批次版本 {{ batch.version }} · 基准目录版本 {{ batch.baseCatalogVersion }}</span><span>{{ batch.fileName || '系统批次' }} · {{ batch.fileSize ?? '—' }} 字节 · {{ batch.totalRows }} 行</span><code>SHA-256 {{ batch.fileSha256 || '系统批次无原文件' }}</code></div>
      <p v-if="running" role="status">服务正在{{ batch.status === 'PARSING' ? '解析' : '校验' }}，每秒查询一次；可关闭向导停止查询。</p>
      <p v-for="(issue,index) in batch.issues" :key="index" :class="issue.level === 'ERROR' ? 'catalog-error' : 'catalog-warning'">文件级 {{ issue.level }} · {{ issue.field }} {{ issue.code }}：{{ issue.message }}</p>
      <div v-if="step >= 2" class="catalog-stats"><div v-for="[label,value] in stats" :key="label"><span>{{ label }}</span><strong>{{ value }}</strong></div></div>
      <CatalogBatchRows v-if="!running && step < 3" :batch-id="batch.batchId" :revision="batch.version" :preview="step === 1" />
      <div v-if="step === 3 && batch.status !== 'COMMITTED'" class="catalog-form-grid">
        <p class="catalog-span">请核对新增、更新、删除数量与每一项“将清空”原值。错误必须修正后新建导入；版本冲突可重新校验。</p>
        <label>变更原因（10—200字）<textarea v-model="confirmation.reason" aria-label="导入变更原因" minlength="10" maxlength="200" /></label><label>输入“确认导入”<input v-model="confirmation.confirmText" aria-label="导入确认文字" /></label>
        <label class="catalog-span catalog-check"><input v-model="confirmation.checked" type="checkbox" />我已核对新增/更新/删除数量与将清空字段</label>
        <label v-if="batch.warnRows || batch.issues?.some(issue => issue.level === 'WARN')" class="catalog-span catalog-check catalog-warning"><input v-model="confirmation.allowWarnings" type="checkbox" />我已逐项阅读并明确认可 WARN 警告</label>
      </div>
      <p v-if="batch.status === 'COMMITTED'" role="status" class="catalog-success">导入已提交，目录版本 {{ batch.committedCatalogVersion }}；旧工作台目录引用已发出刷新通知。</p>
    </template>
    <footer class="catalog-footer">
      <button v-if="step > 0" class="catalog-button" :disabled="busy" @click="step--">上一步</button>
      <button v-if="step === 0" class="catalog-button primary" :disabled="busy || !file || !capabilities.writeAllowed" @click="start">{{ busy ? '上传中…' : '上传并解析' }}</button>
      <button v-if="step > 0 && step < 3" class="catalog-button primary" :disabled="busy || !!running" @click="step++">下一步</button>
      <button v-if="step === 3 && batch?.status !== 'COMMITTED'" class="catalog-button primary" :disabled="!ready || !capabilities.writeAllowed" @click="submit">{{ busy ? '提交中…' : '提交导入' }}</button>
      <button v-if="batch" class="catalog-button" :disabled="busy" @click="resume">重新读取批次</button><button v-if="batch && !['COMMITTED','ROLLED_BACK'].includes(batch.status)" class="catalog-button" :disabled="busy || !capabilities.writeAllowed" @click="revalidate">重新校验</button><button v-if="batch" class="catalog-button" :disabled="busy" @click="invalidate">新建导入</button>
    </footer>
  </section>
</template>
