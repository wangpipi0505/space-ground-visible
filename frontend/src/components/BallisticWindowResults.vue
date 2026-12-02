<script>
export default { name: 'BallisticWindowResults' }
</script>

<script setup>
/**
 * 空间与弹道共用载荷组、候选和弧段展示。空间候选以观测时段为准，弧段只展示窗口摘要；
 * 弹道当后端返回 phasePayloadResults 时，支持在“阶段约束窗口”与“原始可见窗口”之间无损切换查看。
 */
import { computed, ref, shallowRef, watch } from 'vue'
import BallisticTrajectoryView from './BallisticTrajectoryView.vue'
import { formatCameraRoleLabel, formatFlightPhasesLabel } from '../utils/ballisticWindow'

const props = defineProps({ result: { type: null, required: true }, pointOutput: { type: null, required: true }, space: Boolean })
const emit = defineEmits(['edit'])
const hasPhaseResults = computed(() => !props.space && Array.isArray(props.result.phasePayloadResults))
const resultMode = ref(!props.space && Array.isArray(props.result.phasePayloadResults) ? 'phase' : 'raw')
const selectedGroupIndex = ref(0)
const selectedIndex = ref(0)
const selectedArc = shallowRef()
const activeGroups = computed(() =>
  (hasPhaseResults.value && resultMode.value === 'phase'
    ? props.result.phasePayloadResults
    : props.result.payloadResults) || [],
)
const selectedGroup = computed(() => activeGroups.value[selectedGroupIndex.value])
const best = computed(() => selectedGroup.value?.best)
const offsets = computed(() =>
  selectedGroup.value?.allResults.length ? selectedGroup.value.allResults : best.value ? [best.value] : [],
)
const selectedOffset = computed(() => offsets.value[selectedIndex.value])
/** 将服务原有层级摊平成展示行，行内保留实际弧段引用以打开原轨迹。 */
const arcRows = computed(() => {
  const offset = selectedOffset.value
  if (!offset) return []
  return offset.visibleSatellites.flatMap((satellite) =>
    satellite.payloadResults.flatMap((payload) =>
      payload.targets.flatMap((target) =>
        target.visibleArcs.map((arc) => ({
          key: `${satellite.satelliteIndex}/${payload.payloadId}/${target.targetId}/${arc.arcIndex}`,
          satellite,
          payload,
          target,
          arc,
        })),
      ),
    ),
  )
})
watch(
  () => props.result,
  () => {
    resultMode.value = !props.space && Array.isArray(props.result.phasePayloadResults) ? 'phase' : 'raw'
    selectedGroupIndex.value = 0
  },
)
watch(resultMode, () => {
  if (selectedGroupIndex.value >= activeGroups.value.length) {
    selectedGroupIndex.value = 0
  }
  selectedArc.value = undefined
})
watch(
  selectedGroup,
  () => {
    const index = offsets.value.findIndex((offset) => offset.offsetSecond === best.value?.offsetSecond)
    selectedIndex.value = index < 0 ? 0 : index
    selectedArc.value = undefined
  },
  { immediate: true },
)
watch(selectedIndex, () => {
  selectedArc.value = undefined
})
/** 选择对象直接引用服务弧段，不复制/归并点；身份包括当前偏移与四级层次。 */
function showArc(arc, identity) {
  selectedArc.value = {
    arc,
    identity: `偏移${selectedOffset.value?.offsetSecond}秒 / ${identity} / 弧段${arc.arcIndex}`,
  }
}
</script>

<template>
  <section class="ballistic-window-results" aria-label="真实窗口结果">
    <el-form v-if="hasPhaseResults" label-position="top">
      <el-form-item label="结果视图">
        <el-radio-group v-model="resultMode" size="small" data-test="result-mode-switch">
          <el-radio-button label="phase">阶段约束窗口</el-radio-button>
          <el-radio-button label="raw">原始可见窗口</el-radio-button>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <el-form v-if="activeGroups.length" label-position="top"><el-form-item label="载荷类型"><el-select v-model="selectedGroupIndex" data-test="payload-group-select"><el-option v-for="(group, index) in activeGroups" :key="group.payloadType" :value="index" :label="group.payloadType" /></el-select></el-form-item></el-form>
    <div v-if="best" class="ballistic-result-metrics" data-test="best-summary">
      <div><strong>{{ best.visibleArcCount }}</strong><span>可见弧段</span></div><div><strong>{{ best.visibleDurationSec }}<small> s</small></strong><span>累计可见时长</span></div><div><strong>{{ best.offsetSecond }}<small> s</small></strong><span>{{ space ? '最优观测偏移' : '最优发射偏移' }}</span></div>
    </div>
    <p class="ballistic-muted">参考 UTC {{ result.referenceUtc }}</p>
    <p v-if="!offsets.length">服务未返回候选偏移。</p>
    <template v-if="selectedOffset">
      <el-form label-position="top"><el-form-item :label="space ? '候选观测偏移' : '候选发射偏移'"><el-select v-model="selectedIndex" data-test="offset-select"><el-option v-for="(offset, index) in offsets" :key="index" :value="index" :label="`${offset.offsetSecond} 秒 · ${offset.visibleArcCount} 弧 · ${offset.visibleDurationSec} 秒${offset.offsetSecond === best?.offsetSecond ? ' · 最优' : ''}`" /></el-select></el-form-item></el-form>
      <p v-if="space" class="ballistic-muted" data-test="space-candidate-range">观测区间 {{ selectedOffset.startTime }} 至 {{ selectedOffset.endTime }}</p>
      <p v-else class="ballistic-muted">{{ selectedOffset.visiblePointCount }} 个轨迹点 · 累计 {{ selectedOffset.visibleDurationSec }} 秒</p>
      <p v-if="selectedOffset.finalVisibleWindow" class="ballistic-window-range">{{ selectedOffset.finalVisibleWindow.startTime }}<br /><span>至 {{ selectedOffset.finalVisibleWindow.endTime }} UTC</span></p>
      <div class="ballistic-table-scroll" v-if="arcRows.length"><el-table :data="arcRows" border size="small" class="ballistic-arc-table" table-layout="auto">
        <el-table-column label="卫星 / 载荷" min-width="180"><template #default="{ row }"><strong>{{ row.satellite.satelliteName }}</strong><br /><span>{{ row.payload.payloadName }}<template v-if="row.arc.cameraRole">（{{ formatCameraRoleLabel(row.arc.cameraRole, row.arc.payloadType) }}）</template> · 弧 {{ row.arc.arcIndex }}</span></template></el-table-column>
        <el-table-column label="目标 / 时段 (UTC)" min-width="220"><template #default="{ row }"><strong>{{ row.target.targetName }}</strong><template v-if="row.arc.flightPhases && row.arc.flightPhases.length"> · <span>{{ formatFlightPhasesLabel(row.arc.flightPhases) }}</span></template><br />{{ row.arc.startTime }}<br />{{ row.arc.endTime }}</template></el-table-column>
        <el-table-column label="时长" width="100"><template #default="{ row }">{{ row.arc.durationSeconds }} s<template v-if="!space"><br /><span>{{ row.arc.pointCount }} 点</span></template></template></el-table-column>
        <el-table-column v-if="!space" label="轨迹" width="90"><template #default="{ row }"><el-button size="small" data-test="show-trajectory" @click="showArc(row.arc, `${row.satellite.satelliteName}(${row.satellite.satelliteId}) / ${row.payload.payloadName}(${row.payload.payloadId}) / ${row.target.targetName}(${row.target.targetId})`)">轨迹</el-button></template></el-table-column>
      </el-table></div>
      <BallisticTrajectoryView v-if="selectedArc" :points="selectedArc.arc.trajectoryPoints" :identity="selectedArc.identity" :point-output="pointOutput" />
      <details v-if="space && (selectedOffset.totalSkippedPairs || selectedOffset.ephemerisWarnings.length)">
        <summary>跳过 {{ selectedOffset.totalSkippedPairs }} 个组合 · 星历时效提示 {{ selectedOffset.ephemerisWarnings.length }} 项</summary>
        <pre>{{ JSON.stringify({ skippedPairs: selectedOffset.skippedPairs, ephemerisWarnings: selectedOffset.ephemerisWarnings }, null, 2) }}</pre>
      </details>
      <details v-if="!space && selectedOffset.visibleSatellites.length"><summary>时刻、目标与约束详情</summary><p>首目标发射 UTC {{ selectedOffset.launchTimeUtc }} · J2000 {{ selectedOffset.launchTimeJ2000Sec }} 秒</p><p>累计时长按卫星与载荷相加，不对重叠时段去重。</p><pre>{{ JSON.stringify({ targets: selectedOffset.targets, constraints: selectedOffset.visibleSatellites.map(s => ({ satelliteId: s.satelliteId, payloads: s.payloadResults.map(p => ({ payloadId: p.payloadId, ...(p.cameraRole ? { cameraRole: p.cameraRole } : {}), constraint: p.visibilityConstraint })) })) }, null, 2) }}</pre></details>
    </template>
    <div v-if="!selectedOffset || !selectedOffset.visibleArcCount" class="ballistic-empty-state" data-test="window-empty"><span class="ballistic-state-mark">∅</span><h3>未找到可见窗口</h3><p>该偏移没有可见卫星或弧段。</p><p class="ballistic-muted">{{ space ? '可更换观测星、空间目标或观测时间后重新计算。' : hasPhaseResults && resultMode === 'phase' ? '可切换查看“原始可见窗口”对比，或检查目标阶段时刻、最低海拔高度、相机角色与发射时间范围后重新计算。' : '可检查载荷约束与发射时间范围后重新计算；当前结果未提供逐项淘汰原因。' }}</p><div class="ballistic-actions"><el-button data-test="edit-payloads" @click="emit('edit', 'payloads')">{{ space ? '调整观测对象' : '调整载荷约束' }}</el-button><el-button data-test="edit-search" @click="emit('edit', 'search')">调整搜索时间</el-button></div></div>
  </section>
</template>
