<script>
export default { name: 'CurrentMomentVisibilityCheck' }
</script>

<script setup>
/**
 * 3.1 当前时刻可见性验证块（改动方案 B2/T37）：在工作台结果区提供
 * "验证当前时刻可见性"按钮，把结果面板所示同一次仿真停止时刻的信息
 * 传入 2.5 单时刻验证接口，并按接口逐行输出渲染判定结果。
 * 状态与请求全部由 useVisibilityWorkbench 维护，本组件只做展示与事件转发。
 */
const props = defineProps({
  /** 结果面板所示仿真的停止时刻（ISO-8601 UTC）；2.5 请求与展示共用该同一时刻。 */
  stopTime: { type: String, required: true },
  /** 仿真未开始、运行中或停止时刻为空时禁用按钮。 */
  disabled: { type: Boolean, required: true },
  /** 2.5 验证请求进行中，按钮展示加载态。 */
  loading: { type: Boolean, required: true },
  /** 请求参数或载荷配置变更后旧结果过期，需要重新验证。 */
  stale: { type: Boolean, required: true },
  /** 2.5 验证响应 { simulationTimeUtc, results: [...] }；null 表示尚未验证。 */
  result: { type: null, required: true },
  /** 验证失败的中文提示；空串表示无失败。失败时保留旧结果一并展示。 */
  error: { type: String, required: true },
  /** 复用工作台的北京时间格式化，与结果面板其它时刻保持同一展示口径。 */
  formatTime: { type: Function, required: true },
})
const emit = defineEmits(['check'])
/** 载荷类型输出为业务口径：SPACE 对空、GROUND 对地，异常取值原样展示。 */
function payloadTypeText(type) {
  if (type === 'SPACE') return '对空'
  if (type === 'GROUND') return '对地'
  return type || '—'
}
/** 载荷列优先展示接口身份名称，缺省时回退载荷类型口径。 */
function payloadText(row) {
  return row.payloadName || payloadTypeText(row.payloadType)
}
/** 距离与角度允许为 null（视线零长、参考系退化等不可构造场景），统一渲染占位符。 */
function geometryText(value) {
  return value === null || value === undefined ? '—' : String(value)
}
/**
 * 条件名为 2.5 接口冻结集合（EARTH_BLOCK/DISTANCE/SUN_AVOIDANCE/AZIMUTH_WINDOW/
 * ELEVATION_WINDOW/RATE_LIMIT）；可见行无未满足条件，展示占位符。
 */
function conditionText(condition) {
  return condition || '—'
}
</script>

<template>
  <div class="result-block" data-test="current-moment-check">
    <div class="result-block-title">当前时刻可见性验证</div>
    <div class="current-moment-check-bar">
      <el-button
        type="primary"
        size="small"
        data-test="current-moment-check-button"
        :disabled="disabled"
        :loading="loading"
        @click="emit('check')"
      >验证当前时刻可见性</el-button>
      <span v-if="stopTime" class="current-moment-stop-time" data-test="current-moment-stop-time">
        验证时刻：{{ stopTime }}（{{ formatTime(stopTime) }}）
      </span>
      <span v-else class="current-moment-stop-time" data-test="current-moment-stop-time">仿真完成后自动记录验证时刻</span>
      <el-tag v-if="stale && result" type="warning" size="small" data-test="current-moment-check-stale">
        结果已过期，请重新验证
      </el-tag>
    </div>
    <el-alert
      v-if="error"
      class="current-moment-check-error"
      :title="error"
      type="error"
      :closable="false"
      show-icon
      data-test="current-moment-check-error"
    />
    <el-table
      v-if="result"
      :data="result.results"
      size="small"
      max-height="320"
      class="current-moment-check-table"
      data-test="current-moment-check-table"
    >
      <el-table-column prop="satelliteName" label="卫星" min-width="110" />
      <el-table-column label="载荷" width="72">
        <template #default="scope">{{ payloadText(scope.row) }}</template>
      </el-table-column>
      <el-table-column prop="targetName" label="目标" min-width="110" />
      <el-table-column label="距离d（米）" min-width="115" align="right">
        <template #default="scope">{{ geometryText(scope.row.distanceM) }}</template>
      </el-table-column>
      <el-table-column label="α（度）" width="100" align="right">
        <template #default="scope">{{ geometryText(scope.row.alphaDeg) }}</template>
      </el-table-column>
      <el-table-column label="λ（度）" width="100" align="right">
        <template #default="scope">{{ geometryText(scope.row.azimuthDeg) }}</template>
      </el-table-column>
      <el-table-column label="E（度）" width="100" align="right">
        <template #default="scope">{{ geometryText(scope.row.elevationDeg) }}</template>
      </el-table-column>
      <el-table-column label="θ（度）" width="100" align="right">
        <template #default="scope">{{ geometryText(scope.row.sunAvoidanceAngleDeg) }}</template>
      </el-table-column>
      <el-table-column label="ω（度/秒）" width="112" align="right">
        <template #default="scope">{{ geometryText(scope.row.lineOfSightRateDegPerSec) }}</template>
      </el-table-column>
      <el-table-column label="判定" width="80">
        <template #default="scope">
          <el-tag :type="scope.row.visible ? 'success' : 'danger'" size="small">
            {{ scope.row.visible ? '可见' : '不可见' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="首个未满足条件" min-width="140">
        <template #default="scope">{{ conditionText(scope.row.firstFailedCondition) }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
/* ===== 当前时刻可见性验证块：按钮行 + 结果表 ===== */
.current-moment-check-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 14px;
  margin-bottom: 10px;
}
.current-moment-stop-time {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.current-moment-check-error {
  margin-bottom: 10px;
}
</style>
