<script setup>
/**
 * 目标卡片的“目标阶段与高度参数”：录入目标类型、最低海拔高度（米）与相对发射时刻的各阶段秒数。
 * 两路输出互相独立：
 * - 窗口计算：phaseConfigState 经 change 事件把 { active, error, value } 写回父组件的 target.phaseState；
 *   父组件仅在 active 且 value 非空时把 value（targetType、各阶段秒数、minimumAltitudeM）并入 ballistics[i]。
 *   目标类型留空即 active=false，请求恢复为不含阶段字段的原形态。
 * - 阶段注记：report 在阶段参数之外还要求目标 ID 与有效基准发射 UTC，用于本地下载与服务端校验/导出。
 * 相对秒数是唯一输入数据；UTC 输入框只是同一数值的换算显示，修改基准发射后自动回显。
 */
import { computed, onBeforeUnmount, reactive, ref, shallowRef, watch } from 'vue'
import { saveBallisticBlob } from '../api/ballisticHttp'
import { exportTargetPhaseNotes, validateTargetPhaseNotes } from '../api/targetPhaseNotes'
import { isValidLiteralUtc } from '../utils/ballisticWindow'

const props = defineProps({
  inputPrefix: { type: String, required: true },
  targetId: { type: String, required: true },
  targetName: { type: String, required: true },
  baseUtc: { type: String, required: true },
})
const emit = defineEmits(['change'])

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

/** 先检查原始十进制秒数，避免 Number 将毫秒以外的有效位舍入。指数和末尾零不影响有效精度。 */
function toWholeMilliseconds(raw) {
  if (!raw) return NaN
  const [mantissa, exponent = '0'] = raw.toLowerCase().split('e')
  const digits = mantissa.replace(/[-.]/g, '')
  const fractionLength = mantissa.split('.')[1]?.length || 0
  // 毫秒以下仅允许零，包括以指数形式输入的秒数。
  const subMillisecondDigits = fractionLength - Number(exponent) - 3
  if (subMillisecondDigits > 0 && /[1-9]/.test(digits.slice(-subMillisecondDigits))) return NaN
  const millis = Math.round(Number(raw) * 1000)
  return Number.isSafeInteger(millis) ? millis : NaN
}

/** 相对秒数是唯一输入数据。换算到 UTC 时保持毫秒精度，修改发射基准后自动更新回显。 */
const dates = computed(() => {
  const start = Date.parse(baseIso.value)
  return Object.fromEntries(timeFields.value.map(({ key }) => {
    const offsetMs = toWholeMilliseconds(relativeSeconds[key])
    const date = new Date(start + offsetMs)
    const year = date.getUTCFullYear()
    return [key, Number.isFinite(start) && year >= 100 && year <= 9999 ? date.toISOString() : '']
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

/**
 * 窗口计算阶段参数校验：接口接收相对发射秒数与最低海拔高度（米），即使网络源未预先提供发射 UTC 也可直接用秒数计算；
 * 若已提供有效基准 UTC，同时要求换算出的绝对时刻落在支持年份范围内。
 * 边界约定与后端一致：秒数须为非负且最多三位小数；海拔允许零与负值；再入开始可等于助推结束、滑翔开始可等于助推结束，
 * 但滑翔结束须严格晚于滑翔开始。value 为 null 表示当前输入不可提交，error 给出阻断计算的原因。
 */
const phaseConfigState = computed(() => {
  if (!targetType.value) return { active: false, error: '', value: null }
  const seconds = {}
  for (const { key, label } of timeFields.value) {
    const millis = toWholeMilliseconds(relativeSeconds[key])
    const value = Number(relativeSeconds[key])
    if (!Number.isFinite(millis) || value < 0) {
      return { active: true, error: `请填写有效的${label}秒数（非负，最多三位小数）。`, value: null }
    }
    if (baseIso.value && !dates.value[key]) {
      return {
        active: true,
        error: `${label}时刻按基准发射 UTC 换算后超出可表示的年份范围（0100—9999 年），请检查基准发射 UTC 或该秒数。`,
        value: null,
      }
    }
    seconds[key] = value
  }
  if (targetType.value === 'HYPERSONIC') {
    if (seconds.glideStartSec < seconds.boostDurationSec) {
      return { active: true, error: '滑翔开始不得早于助推结束。', value: null }
    }
    if (seconds.glideEndSec <= seconds.glideStartSec) {
      return { active: true, error: '滑翔结束须晚于滑翔开始。', value: null }
    }
    if (seconds.reentryStartSec < seconds.glideEndSec) {
      return { active: true, error: '再入开始不得早于滑翔结束。', value: null }
    }
  } else if (seconds.reentryStartSec < seconds.boostDurationSec) {
    return { active: true, error: '再入开始不得早于助推结束。', value: null }
  }
  const altitude = Number(minimumAltitudeM.value)
  if (!minimumAltitudeM.value || !Number.isFinite(altitude)) {
    return { active: true, error: '请填写有效的最低海拔高度（米）。', value: null }
  }
  return {
    active: true,
    error: '',
    value: {
      targetType: targetType.value,
      ...seconds,
      minimumAltitudeM: altitude,
    },
  }
})

/**
 * 把阶段参数状态同步给父组件。immediate 保证组件挂载（含切换已生成弹道后的重挂载）时父组件先收到一次初始状态，
 * 避免沿用上一张卡片的旧参数；此后每次表单或基准 UTC 变化都会重新发出一个新对象。
 * value 只含 targetType、各阶段秒数与 minimumAltitudeM（单位秒/米，均为 number），不含目标身份；
 * 目标 ID 与名称由父组件拼请求时实时读取，因此改名不会造成这里的值过期。
 */
watch(phaseConfigState, (state) => emit('change', state), { immediate: true })

/** 阶段注记 JSON 导出/校验还须提供非空白目标 ID 与有效基准发射 UTC 以派生 phaseUtc。 */
const report = computed(() => {
  if (!targetType.value) return {}
  if (!props.targetId.trim()) return { error: '请填写目标 ID。' }
  if (!baseIso.value) return { error: '请填写有效的基准发射 UTC 以换算阶段时刻。' }
  if (phaseConfigState.value.error) return { error: phaseConfigState.value.error }
  const phaseUtc = {}
  for (const { key, utcKey } of timeFields.value) {
    phaseUtc[utcKey] = dates.value[key]
  }
  const input = {
    targetId: props.targetId,
    targetName: props.targetName,
    baseLaunchUtc: baseIso.value,
    ...phaseConfigState.value.value,
  }
  return { input, data: { schemaVersion: 1, ...input, phaseUtc } }
})

/** 注记 JSON 来自页面表单快照，只包含人工录入的数据及其 UTC 表示。 */
function downloadNotes() {
  if (report.value.data) {
    const json = JSON.stringify(report.value.data, null, 2) + '\n'
    saveBallisticBlob(new Blob([json], { type: 'application/json;charset=utf-8' }), '目标阶段注记.json')
  }
}

const pendingRequest = shallowRef(null)
const serviceError = ref('')
const validatedNotes = shallowRef(null)

/** 每张卡片控制自己的请求。切换生成记录会销毁组件，普通编辑则使之前的服务端结果过期。 */
function invalidateServiceResult() {
  pendingRequest.value?.abort()
  pendingRequest.value = null
  validatedNotes.value = null
  serviceError.value = ''
}
watch(report, invalidateServiceResult)
onBeforeUnmount(invalidateServiceResult)

async function submitNotes(action) {
  const snapshot = report.value
  if (!snapshot.input || pendingRequest.value) return
  const request = new AbortController()
  pendingRequest.value = request
  serviceError.value = ''
  try {
    const download = action === 'export'
    const response = download
      ? await exportTargetPhaseNotes(snapshot.input, request.signal)
      : await validateTargetPhaseNotes(snapshot.input, request.signal)
    if (request.signal.aborted || report.value !== snapshot) return
    if (download) saveBallisticBlob(response, '目标阶段注记.json')
    else validatedNotes.value = response
  } catch (error) {
    if (!request.signal.aborted && report.value === snapshot) {
      serviceError.value = error.message || '阶段注记服务请求失败。'
    }
  } finally {
    if (pendingRequest.value === request) pendingRequest.value = null
  }
}
</script>

<template>
  <details data-test="target-phase-notes">
    <summary>目标阶段与高度参数</summary>
    <p class="ballistic-muted">选择目标类型后，最低海拔高度与各阶段时刻均为必填，并参与阶段与最低海拔高度窗口计算；留空目标类型则不启用阶段约束。相对秒数以发射时刻为零点；海拔按 WGS84 椭球高计算（米），允许零与负值。也可独立校验和导出阶段注记。</p>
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
      <p v-if="phaseConfigState.error" class="ballistic-error" role="alert" data-test="phase-config-error">{{ phaseConfigState.error }}</p>
      <p v-else-if="report.error" class="ballistic-muted" role="status" data-test="phase-notes-error">{{ report.error }}</p>
      <div class="ballistic-actions">
        <el-button :disabled="!report.data" data-test="download-phase-notes" @click="downloadNotes">下载阶段注记 JSON</el-button>
        <el-button :disabled="!report.data || !!pendingRequest" data-test="validate-phase-notes" @click="submitNotes('validate')">服务端校验</el-button>
        <el-button :disabled="!report.data || !!pendingRequest" data-test="export-phase-notes" @click="submitNotes('export')">服务端下载 JSON</el-button>
      </div>
      <p v-if="pendingRequest" class="ballistic-muted" role="status">正在请求阶段注记服务…</p>
      <p v-if="serviceError" class="ballistic-error" role="alert" data-test="phase-service-error">{{ serviceError }}</p>
      <details v-if="validatedNotes" open>
        <summary>服务端校验结果</summary>
        <pre data-test="validated-phase-notes">{{ JSON.stringify(validatedNotes, null, 2) }}</pre>
      </details>
    </template>
  </details>
</template>
