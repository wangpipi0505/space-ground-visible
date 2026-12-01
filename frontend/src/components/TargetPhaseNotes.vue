<script setup>
import { computed, reactive, ref } from 'vue'
import { saveBallisticBlob } from '../api/ballisticHttp'
import { isValidLiteralUtc } from '../utils/ballisticWindow'

const props = defineProps({
  inputPrefix: { type: String, required: true },
  targetId: { type: String, required: true },
  targetName: { type: String, required: true },
  baseUtc: { type: String, required: true },
})

const targetType = ref('')
const minimumAltitudeM = ref('')
const relativeSeconds = reactive({
  boostDurationSec: '',
  glideStartSec: '',
  glideEndSec: '',
  reentryStartSec: '',
})
const boost = { key: 'boostDurationSec', label: '助推时长', utcKey: 'boostEndUtc', utcLabel: '助推结束' }
const glide = [
  { key: 'glideStartSec', label: '滑翔开始', utcKey: 'glideStartUtc', utcLabel: '滑翔开始' },
  { key: 'glideEndSec', label: '滑翔结束', utcKey: 'glideEndUtc', utcLabel: '滑翔结束' },
]
const reentry = { key: 'reentryStartSec', label: '再入开始', utcKey: 'reentryStartUtc', utcLabel: '再入开始' }
const timeFields = computed(() => targetType.value === 'HYPERSONIC' ? [boost, ...glide, reentry] : [boost, reentry])

/** 发射时刻按页面原有 UTC 字面格式读取，避免浏览器时区参与日期换算。 */
const baseIso = computed(() => {
  const value = props.baseUtc.trim()
  if (!value || !isValidLiteralUtc(value)) return ''
  const millis = Date.parse(value.replace(/\//g, '-').replace(' ', 'T') + 'Z')
  return Number.isFinite(millis) ? new Date(millis).toISOString() : ''
})

/** 相对秒数是唯一输入数据。换算到 UTC 时保持毫秒精度，修改发射基准后自动更新回显。 */
const dates = computed(() => {
  const start = Date.parse(baseIso.value)
  return Object.fromEntries(timeFields.value.map(({ key }) => {
    const raw = relativeSeconds[key]
    const seconds = Number(raw)
    const offsetMs = Math.round(seconds * 1000)
    if (!raw || !Number.isSafeInteger(offsetMs) || seconds !== offsetMs / 1000) return [key, '']
    const date = new Date(start + offsetMs)
    const year = date.getUTCFullYear()
    return [key, year >= 100 && year <= 9999 ? date.toISOString() : '']
  }))
})

/** datetime-local 表示 UTC 字面量。分钟精度的值也是合法输入，缺少的秒数按零处理。 */
function setPhaseUtc(key, value) {
  if (!value) {
    relativeSeconds[key] = ''
    return
  }
  const deltaMs = Date.parse(value + 'Z') - Date.parse(baseIso.value)
  if (Number.isSafeInteger(deltaMs)) relativeSeconds[key] = String(deltaMs / 1000)
}

/** 校验只用于阶段注记下载。海拔允许零和负值，且起止边界可以紧邻。 */
const report = computed(() => {
  if (!targetType.value) return {}
  if (!baseIso.value) return { error: '请填写有效的基准发射 UTC 以换算阶段时刻。' }
  const fields = timeFields.value
  const seconds = {}
  const phaseUtc = {}
  for (const { key, label, utcKey } of fields) {
    const value = Number(relativeSeconds[key])
    if (value < 0 || !dates.value[key]) return { error: `请填写有效的${label}秒数（非负，最多三位小数）。` }
    seconds[key] = value
    phaseUtc[utcKey] = dates.value[key]
  }
  if (targetType.value === 'HYPERSONIC') {
    if (seconds.glideStartSec < seconds.boostDurationSec) return { error: '滑翔开始不得早于助推结束。' }
    if (seconds.glideEndSec <= seconds.glideStartSec) return { error: '滑翔结束须晚于滑翔开始。' }
    if (seconds.reentryStartSec < seconds.glideEndSec) return { error: '再入开始不得早于滑翔结束。' }
  } else if (seconds.reentryStartSec < seconds.boostDurationSec) {
    return { error: '再入开始不得早于助推结束。' }
  }
  const altitude = Number(minimumAltitudeM.value)
  if (!minimumAltitudeM.value || !Number.isFinite(altitude)) return { error: '请填写有效的最低海拔高度（米）。' }
  return {
    data: {
      schemaVersion: 1,
      targetId: props.targetId,
      targetName: props.targetName,
      targetType: targetType.value,
      baseLaunchUtc: baseIso.value,
      ...seconds,
      minimumAltitudeM: altitude,
      phaseUtc,
    },
  }
})

/** 注记 JSON 来自页面表单快照，只包含人工录入的数据及其 UTC 表示。 */
function downloadNotes() {
  if (report.value.data) {
    const json = JSON.stringify(report.value.data, null, 2) + '\n'
    saveBallisticBlob(new Blob([json], { type: 'application/json;charset=utf-8' }), '目标阶段注记.json')
  }
}
</script>

<template>
  <details data-test="target-phase-notes">
    <summary>目标阶段注记</summary>
    <p class="ballistic-muted">用于记录和导出外部提供的阶段信息。相对秒数以基准发射时刻为零点。</p>
    <el-form label-position="top" class="ballistic-field-grid">
      <el-form-item label="目标类型" :for="inputPrefix + '-type'">
        <el-select :id="inputPrefix + '-type'" v-model="targetType" clearable data-test="phase-target-type">
          <el-option label="弹道" value="BALLISTIC" />
          <el-option label="高超" value="HYPERSONIC" />
        </el-select>
      </el-form-item>
      <el-form-item v-if="targetType" label="最低海拔高度（米）" :for="inputPrefix + '-altitude'">
        <el-input :id="inputPrefix + '-altitude'" v-model="minimumAltitudeM" type="number" step="any" data-test="minimumAltitudeM" />
      </el-form-item>
    </el-form>
    <template v-if="targetType">
      <p class="ballistic-muted">
        换算基准 {{ baseIso ? baseIso.slice(0, -1).replace('T', ' ') + ' UTC' : '待填写基准发射 UTC' }}
      </p>
      <el-form v-for="field in timeFields" :key="field.key" label-position="top" class="ballistic-field-grid">
        <el-form-item :label="field.label + '（秒）'" :for="inputPrefix + '-' + field.key">
          <el-input
            :id="inputPrefix + '-' + field.key"
            v-model="relativeSeconds[field.key]"
            type="number"
            min="0"
            step="0.001"
            :data-test="field.key"
          />
        </el-form-item>
        <el-form-item :label="field.utcLabel + '（UTC）'" :for="inputPrefix + '-' + field.utcKey">
          <el-input
            :id="inputPrefix + '-' + field.utcKey"
            :value="dates[field.key].slice(0, -1)"
            type="datetime-local"
            step="0.001"
            :disabled="!baseIso"
            :data-test="field.key + '-utc'"
            @input="setPhaseUtc(field.key, $event)"
          />
        </el-form-item>
      </el-form>
      <p v-if="report.error" class="ballistic-muted" role="status">{{ report.error }}</p>
      <el-button :disabled="!report.data" data-test="download-phase-notes" @click="downloadNotes">下载阶段注记 JSON</el-button>
    </template>
  </details>
</template>
