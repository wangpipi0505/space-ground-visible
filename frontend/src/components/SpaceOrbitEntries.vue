<script>
export default { name: 'SpaceOrbitEntries' }
</script>

<script setup>
/** 观测星和目标共用目录、文件及手工轨道录入。只有观测星提供本次计算载荷。 */
import { ref } from 'vue'
import { getApi } from '../api/client'
import { saveBallisticBlob } from '../api/ballisticHttp'
import { createDefaultPayload, standardPayloadFields } from '../utils/standardPayload'
import { emptySpaceOrbit, parseSpaceOrbitFile, spaceOrbitFields, SPACE_ORBIT_CSV_HEADER } from '../utils/spaceOrbitInput'
import StandardPayloadEditor from './StandardPayloadEditor.vue'

const props = defineProps({ entries: { type: Array, required: true }, observer: Boolean, disabled: Boolean })
const emit = defineEmits(['input', 'busy'])
const error = ref('')
const busy = ref(false)
let sequence = 0

function setBusy(value) {
  busy.value = value
  emit('busy', value)
}

function addRows(rows) {
  const key = props.observer ? 'satelliteId' : 'targetId'
  const label = props.observer ? '手工观测卫星' : '手工空间目标'
  emit('input', [...props.entries, ...rows.map((row) => ({
    ...row, [key]: `${props.observer ? 'OBS' : 'TGT'}-${++sequence}`,
    name: row.name || `${label}${sequence}`, payloads: props.observer ? [newPayload(1)] : [],
  }))])
}

function newPayload(index) {
  return { payloadName: `载荷${index}`, ...createDefaultPayload('SPACE') }
}

function patchEntry(index, fields) {
  emit('input', props.entries.map((entry, n) => n === index ? { ...entry, ...fields } : entry))
}

function patchOrbit(index, field, value) {
  patchEntry(index, { orbit: { ...props.entries[index].orbit, [field]: value } })
}

function patchPayload(index, payloadIndex, fields) {
  patchEntry(index, { payloads: props.entries[index].payloads.map((payload, n) => n === payloadIndex ? { ...payload, ...fields } : payload) })
}

async function upload(file) {
  if (busy.value || props.disabled || !file.raw) return
  setBusy(true)
  error.value = ''
  try {
    if (file.raw.size > 2 * 1024 * 1024) throw new Error('轨道文件不能超过 2 MiB')
    addRows(parseSpaceOrbitFile(file.raw.name, await file.raw.text()))
  } catch (failure) {
    error.value = failure.message || '轨道文件读取失败'
  } finally {
    setBusy(false)
  }
}

/** 复制目录对空配置到临时编辑器，长期配置继续由既有工作台维护。 */
async function editSavedPayload(index, entry) {
  setBusy(true)
  error.value = ''
  try {
    const result = await getApi(`/satellites/${entry.catalogId}/payload-profiles`)
    const saved = result.profiles.find((profile) => profile.payloadType === 'SPACE')
    patchEntry(index, { payloads: [saved ? { payloadName: '对空载荷', ...standardPayloadFields(saved) } : newPayload(1)] })
  } catch (failure) {
    error.value = failure.message || '目录载荷读取失败'
  } finally {
    setBusy(false)
  }
}

function downloadTemplate() {
  saveBallisticBlob(new Blob([SPACE_ORBIT_CSV_HEADER + '\n'], { type: 'text/csv;charset=utf-8' }), '六根数模板.csv')
}
</script>

<template>
  <fieldset :disabled="disabled || busy" class="ballistic-native-form ballistic-panel" :data-test="observer ? 'space-observer-inputs' : 'space-target-inputs'">
    <legend>{{ observer ? '观测卫星与载荷' : '空间目标' }}</legend>
    <div>
      <slot />
      <div class="ballistic-actions">
        <el-upload action="" :auto-upload="false" :show-file-list="false" accept=".csv,.tle,.txt" :disabled="disabled || busy" :on-change="upload">
          <el-button size="small" :loading="busy">上传轨道文件</el-button>
        </el-upload>
        <el-button size="small" data-test="add-space-orbit" @click="addRows([{ orbit: emptySpaceOrbit() }])">手动新增</el-button>
        <el-button size="small" @click="downloadTemplate">下载 CSV 模板</el-button>
      </div>
      <p class="ballistic-muted">支持 UTF-8 六根数 CSV 和 TLE 文本。</p>
      <p v-if="error" class="ballistic-error" role="alert">{{ error }}</p>
      <details v-for="(entry, index) in entries" :key="entry.satelliteId || entry.targetId" class="ballistic-payload-item" :data-test="entry.catalogId == null ? 'space-inline-entry' : 'space-catalog-entry'">
        <summary><strong>{{ entry.name }}</strong><span class="ballistic-muted">{{ entry.catalogId == null ? entry.orbit.modelType : '目录轨道' }}</span></summary>
        <el-form v-if="entry.orbit" label-position="top" :disabled="disabled || busy">
          <div class="ballistic-field-grid">
            <el-form-item label="名称"><el-input :value="entry.name" data-field="name" @input="patchEntry(index, { name: $event })" /></el-form-item>
            <el-form-item label="轨道类型"><el-select :value="entry.orbit.modelType" @input="patchEntry(index, { orbit: emptySpaceOrbit($event) })"><el-option label="六根数" value="KEPLER_6" /><el-option label="TLE 两行根数" value="TLE_SGP4" /></el-select></el-form-item>
          </div>
          <template v-if="entry.orbit.modelType === 'KEPLER_6'">
            <div class="ballistic-field-grid ballistic-search-fields">
              <el-form-item v-for="[field, label] in spaceOrbitFields" :key="field" :label="label"><el-input type="number" step="any" :value="entry.orbit[field] ?? ''" :data-field="field" @input="patchOrbit(index, field, $event === '' ? null : Number($event))" /></el-form-item>
            </div>
            <el-form-item label="历元 UTC"><el-input :value="entry.orbit.epochUtc" data-field="epochUtc" placeholder="2026-07-01T10:00:00Z" @input="patchOrbit(index, 'epochUtc', $event)" /></el-form-item>
          </template>
          <template v-else>
            <el-form-item label="TLE 第一行"><el-input :value="entry.orbit.line1" data-field="line1" @input="patchOrbit(index, 'line1', $event)" /></el-form-item>
            <el-form-item label="TLE 第二行"><el-input :value="entry.orbit.line2" data-field="line2" @input="patchOrbit(index, 'line2', $event)" /></el-form-item>
          </template>
        </el-form>
        <section v-if="observer" class="ballistic-panel">
          <div class="ballistic-section-heading"><h3>载荷约束</h3><el-button size="small" @click="patchEntry(index, { payloads: [...entry.payloads, newPayload(entry.payloads.length + 1)] })">新增载荷</el-button></div>
          <p v-if="!entry.payloads.length" class="ballistic-muted">默认使用对空载荷。目录有已保存对空配置时优先使用。</p>
          <el-button v-if="entry.catalogId != null && !entry.payloads.length" size="small" @click="editSavedPayload(index, entry)">载入目录对空载荷编辑</el-button>
          <details v-for="(payload, n) in entry.payloads" :key="n" class="ballistic-payload-item" data-test="space-payload-editor">
            <summary>{{ payload.payloadName }} · {{ payload.payloadType }}</summary>
            <el-form label-position="top" :disabled="disabled || busy"><el-form-item label="载荷名称"><el-input :value="payload.payloadName" @input="patchPayload(index, n, { payloadName: $event })" /></el-form-item></el-form>
            <StandardPayloadEditor compact :model-value="payload" :disabled="disabled || busy"
              @update:modelValue="patchPayload(index, n, $event)" @selectType="patchPayload(index, n, createDefaultPayload($event))" />
            <el-button size="small" @click="patchEntry(index, { payloads: entry.payloads.filter((item, k) => k !== n) })">删除载荷</el-button>
          </details>
        </section>
        <el-button size="small" @click="emit('input', entries.filter((item, n) => n !== index))">移除对象</el-button>
      </details>
    </div>
  </fieldset>
</template>
