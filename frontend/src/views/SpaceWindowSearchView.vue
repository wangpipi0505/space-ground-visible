<script>
export default { name: 'SpaceWindowSearchView' }
</script>

<script setup>
/** 独立空间窗口页面。统一提交目录或内联轨道，按字面 UTC 搜索，保留本次响应原字节。 */
import { computed, onMounted, reactive, ref, shallowRef } from 'vue'
import { getApi, postApi, searchSpaceWindows } from '../api/client'
import { saveBallisticBlob } from '../api/ballisticHttp'
import BallisticWindowResults from '../components/BallisticWindowResults.vue'
import SpaceOrbitEntries from '../components/SpaceOrbitEntries.vue'
import { spaceOrbitRequestEntry } from '../utils/spaceOrbitInput'

const TARGET_PAGE_SIZE = 50
const MAX_CANDIDATES = 361
const observers = ref([])
const targetPage = ref([])
const satelliteEntries = ref([])
const targetEntries = ref([])
const observerBusy = ref(false)
const targetBusy = ref(false)
const pageNumber = ref(1)
const targetTotal = ref(0)
const loadingCatalog = ref(false)
const catalogError = ref('')
const calculating = ref(false)
const error = ref('')
const submitted = shallowRef()
const submittedForm = ref('')
const result = shallowRef()
const selectionSection = ref()
const searchSection = ref()
const form = reactive({
  startTime: '', endTime: '',
  startOffsetSec: 0, stepSizeSec: 10, numCalculations: 1, coarseStepSec: 60, fineStepSec: 1,
})
const formSnapshot = () => JSON.stringify([form, satelliteEntries.value, targetEntries.value])
const changedSinceSubmission = computed(() => submittedForm.value !== formSnapshot())
const observerCatalogIds = computed(() => satelliteEntries.value.filter((entry) => entry.catalogId != null).map((entry) => entry.catalogId))
const targetCatalogIds = computed(() => targetEntries.value.filter((entry) => entry.catalogId != null).map((entry) => entry.catalogId))

/** 选择跨页保留名称及 ID，查询目录的总命中 ID 仅用于原规划工作台。 */
const targetOptions = computed(() => [...new Map(
  [...targetEntries.value.filter((entry) => entry.catalogId != null).map((entry) => ({ id: entry.catalogId, name: entry.name })),
    ...targetPage.value].map((target) => [target.id, target]),
).values()])

/** 目录选择只替换目录部分。保留仍被选择的目录对象载荷和所有内联轨道。 */
function selectCatalog(ids, observer) {
  const entries = observer ? satelliteEntries : targetEntries
  const options = observer ? observers.value : targetOptions.value
  const key = observer ? 'satelliteId' : 'targetId'
  const previous = new Map(entries.value.filter((row) => row.catalogId != null).map((row) => [row.catalogId, row]))
  entries.value = [
    ...ids.map((id) => previous.get(id) || {
      catalogId: id, [key]: String(id), name: options.find((item) => item.id === id)?.name || String(id), payloads: [],
    }),
    ...entries.value.filter((row) => row.catalogId == null),
  ]
}

/** 同一次加载结束后才允许翻页，旧选择始终可在多选框中撤销。 */
async function loadCatalog(page, loadObservers = false) {
  if (loadingCatalog.value) return
  loadingCatalog.value = true
  catalogError.value = ''
  pageNumber.value = page
  try {
    const [satellites, targets] = await Promise.all([
      loadObservers ? getApi('/satellites/options') : observers.value,
      postApi('/targets/query', { pageNumber: page, pageSize: TARGET_PAGE_SIZE }),
    ])
    observers.value = satellites
    targetPage.value = targets.targets
    targetTotal.value = targets.total
    pageNumber.value = targets.pageNumber
  } catch (failure) {
    targetPage.value = []
    catalogError.value = failure.message || '目录加载失败'
  } finally {
    loadingCatalog.value = false
  }
}

onMounted(() => loadCatalog(1, true))

/** datetime-local 在本页表示 UTC 字面量，显式追加 Z，避免浏览器按操作系统时区解释。 */
function requestFromForm() {
  if (!satelliteEntries.value.length || !targetEntries.value.length) {
    throw new Error('请选择至少一颗观测卫星和一个空间目标')
  }
  const start = Date.parse(`${form.startTime}Z`)
  const end = Date.parse(`${form.endTime}Z`)
  if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) {
    throw new Error('请填写有效的 UTC 观测起止时间')
  }
  const { startOffsetSec, stepSizeSec, numCalculations, coarseStepSec, fineStepSec } = form
  if (![startOffsetSec, stepSizeSec, numCalculations].every(Number.isSafeInteger) ||
      stepSizeSec <= 0 || numCalculations < 1 || numCalculations > MAX_CANDIDATES) {
    throw new Error(`偏移参数须为整数，步长大于 0 秒，计算次数为 1 到 ${MAX_CANDIDATES}`)
  }
  const last = BigInt(startOffsetSec) + BigInt(stepSizeSec) * BigInt(numCalculations - 1)
  if (last > BigInt(Number.MAX_SAFE_INTEGER)) throw new Error('末次偏移超出安全整数范围')
  if (!Number.isFinite(coarseStepSec) || !Number.isFinite(fineStepSec) ||
      fineStepSec < 0.001 || coarseStepSec < fineStepSec) {
    throw new Error('粗选步长须不小于精选步长，精选步长至少为 0.001 秒')
  }
  return {
    ...form,
    satellites: satelliteEntries.value.map((entry) => spaceOrbitRequestEntry(entry, true)),
    targets: targetEntries.value.map((entry) => spaceOrbitRequestEntry(entry, false)),
    startTime: new Date(start).toISOString(),
    endTime: new Date(end).toISOString(),
  }
}

async function calculate() {
  if (calculating.value || observerBusy.value || targetBusy.value) return
  error.value = ''
  result.value = undefined
  calculating.value = true
  try {
    const request = requestFromForm()
    const snapshot = formSnapshot()
    result.value = await searchSpaceWindows(request)
    submitted.value = request
    submittedForm.value = snapshot
  } catch (failure) {
    error.value = failure.message || '空间目标可见窗口计算失败'
  } finally {
    calculating.value = false
  }
}

function downloadJson() {
  if (result.value) {
    saveBallisticBlob(new Blob([result.value.rawBytes], { type: 'application/json;charset=utf-8' }), '空间目标可见窗口.json')
  }
}

function edit(section) {
  const element = section === 'search' ? searchSection.value : selectionSection.value
  element?.scrollIntoView({ block: 'nearest' })
  element?.querySelector('input')?.focus()
}
</script>

<template>
  <section class="ballistic-workspace" aria-label="空间目标可见窗口计算" data-test="space-window-view">
    <header class="ballistic-page-header"><h2>空间目标可见窗口计算</h2></header>
    <div class="ballistic-workbench-grid">
      <div class="ballistic-input-column">
        <div class="ballistic-input-scroll">
          <div ref="selectionSection">
            <SpaceOrbitEntries :entries="satelliteEntries" observer :disabled="calculating"
              @input="satelliteEntries = $event" @busy="observerBusy = $event">
              <el-form label-position="top" :disabled="calculating || observerBusy">
              <el-form-item label="观测卫星">
                <el-select :value="observerCatalogIds" multiple filterable :loading="loadingCatalog" :disabled="loadingCatalog || observerBusy" data-test="space-observers" placeholder="从目录选择观测卫星" @input="selectCatalog($event, true)">
                  <el-option v-for="item in observers" :key="item.id" :value="item.id" :label="`${item.name} (${item.id})`" />
                </el-select>
              </el-form-item>
              </el-form>
            </SpaceOrbitEntries>
          </div>
          <SpaceOrbitEntries :entries="targetEntries" :disabled="calculating" @input="targetEntries = $event" @busy="targetBusy = $event">
            <el-form label-position="top" :disabled="calculating || targetBusy">
              <el-form-item label="空间目标">
                <el-select :value="targetCatalogIds" multiple filterable :loading="loadingCatalog" :disabled="loadingCatalog || targetBusy" data-test="space-targets" placeholder="从目录选择空间目标" @input="selectCatalog($event, false)">
                  <el-option v-for="item in targetOptions" :key="item.id" :value="item.id" :label="`${item.name} (${item.id})`" />
                </el-select>
              </el-form-item>
              <el-pagination v-if="targetTotal > TARGET_PAGE_SIZE" class="table-pagination" layout="total, prev, pager, next"
                :current-page="pageNumber" :page-size="TARGET_PAGE_SIZE" :total="targetTotal" :disabled="loadingCatalog || calculating || targetBusy"
                @current-change="loadCatalog($event)" />
            </el-form>
            <div v-if="catalogError" class="ballistic-error" role="alert">
              <p>{{ catalogError }}</p><el-button size="small" @click="loadCatalog(pageNumber, true)">重新加载目录</el-button>
            </div>
          </SpaceOrbitEntries>
          <fieldset ref="searchSection" :disabled="calculating" class="ballistic-native-form ballistic-panel">
            <legend>观测时间搜索</legend>
            <div>
              <el-form label-position="top" class="ballistic-field-grid" :disabled="calculating">
                <el-form-item label="基准开始 (UTC)"><el-input v-model="form.startTime" type="datetime-local" step="1" data-test="space-start-time" /></el-form-item>
                <el-form-item label="基准结束 (UTC)"><el-input v-model="form.endTime" type="datetime-local" step="1" data-test="space-end-time" /></el-form-item>
              </el-form>
              <el-form label-position="top" class="ballistic-field-grid ballistic-search-fields" :disabled="calculating">
                <el-form-item label="起始偏移 (s)"><el-input v-model.number="form.startOffsetSec" type="number" step="1" data-test="space-offset-start" /></el-form-item>
                <el-form-item label="步长 (s)"><el-input v-model.number="form.stepSizeSec" type="number" step="1" data-test="space-offset-step" /></el-form-item>
                <el-form-item label="计算次数"><el-input v-model.number="form.numCalculations" type="number" step="1" data-test="space-offset-count" /></el-form-item>
              </el-form>
              <p class="ballistic-muted">每个偏移同时移动开始和结束时刻。</p>
              <details>
                <summary>采样参数</summary>
                <el-form label-position="top" class="ballistic-field-grid" :disabled="calculating">
                  <el-form-item label="粗选步长 (s)"><el-input v-model.number="form.coarseStepSec" type="number" step="any" /></el-form-item>
                  <el-form-item label="精选步长 (s)"><el-input v-model.number="form.fineStepSec" type="number" step="any" /></el-form-item>
                </el-form>
              </details>
            </div>
          </fieldset>
        </div>
        <div class="ballistic-compute-bar">
          <span>{{ satelliteEntries.length }} 颗观测星 · {{ targetEntries.length }} 个空间目标</span>
          <el-button type="primary" :loading="calculating" :disabled="loadingCatalog || observerBusy || targetBusy" data-test="compute-space-window" @click="calculate">计算可见窗口</el-button>
        </div>
      </div>
      <aside class="ballistic-results-column ballistic-panel" aria-label="空间窗口计算结果" :aria-busy="String(calculating)">
        <div class="ballistic-section-heading"><h3>窗口结果</h3></div>
        <p v-if="error" class="ballistic-error" role="alert">{{ error }}</p>
        <div v-else-if="calculating" class="ballistic-empty-state" role="status"><h3>正在搜索可见窗口</h3></div>
        <template v-else-if="result">
          <p v-if="changedSinceSubmission" class="ballistic-change-notice" role="status">参数已修改，当前仍显示上次计算结果。</p>
          <BallisticWindowResults :result="result.response" :point-output="0" space @edit="edit" />
          <details class="ballistic-result-details">
            <summary>计算记录与导出</summary>
            <el-button @click="downloadJson">下载原始响应 JSON</el-button>
            <pre>{{ JSON.stringify(submitted, null, 2) }}</pre>
          </details>
        </template>
        <div v-else class="ballistic-empty-state"><h3>等待计算</h3><p>选择观测星、目标及 UTC 时段后，点击“计算可见窗口”。</p></div>
      </aside>
    </div>
  </section>
</template>
