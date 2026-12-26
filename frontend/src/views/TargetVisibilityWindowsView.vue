<script>
export default { name: 'TargetVisibilityWindowsView' }
</script>

<script setup>
/**
 * 2.1 目标可见窗口计算独立页面（改动方案 B3/T38 新增；与既有弹道/空间窗口页面并列，
 * 不动任何现有页面与既有接口）。
 *
 * <p>输入区：红方卫星多星列表（历元、六根数/TLE，propMode 由轨道类型显式派生）、
 * 蓝方三类目标分组添加（卫星：propMode；导弹：轨迹文件上传 + 发射时间；地面建筑：经纬高）、
 * 计算时间（开始 + 结束/时长 二选一）、外推档位（缺省 J2 RK4，当前唯一接入档位）。
 * 结果区：行头卫星列表（名称/目标数量/观测总时长）+ 行展开详情表（目标名称/载荷类型/
 * 起止/时长），带加载态与失败提示。次入口"单时刻验证"复用同一输入表单：时间切换为
 * 单一时刻，调用 2.5 单时刻验证接口（/visibility-check）并按其逐行输出渲染，
 * 与 3.1 工作台验证按钮互不影响。</p>
 *
 * <p>轨道校验复用 utils/spaceOrbitInput（与既有空间窗口页面同一套字段与中文文案），
 * 轨迹上传复用既有弹道文件服务（201 引用 serverPath 后按 2.1 契约提交 trajectoryPath）。
 * 载荷不提供编辑入口：提交时为每颗红方卫星显式附带"标准默认对空 + 标准默认对地"双载荷
 * （参数与共用编辑器默认值 utils/standardPayload 逐字段一致）。
 * STK06 缺陷1 修复（2026-12-27，STK03 findings#3 登记）：此前请求不带 payloads，后端对
 * 缺省口径只回填一枚"标准默认对空"载荷（距离 1000~4000 km、方位 (90,270]、俯仰 [-4,60]），
 * 实测在 STK03-B3 同参场景（D-SAT 六根数 × 地面点乌鲁木齐 + 蓝方 TLE 星，
 * 2026-12-22 00:00~02:00 J2_RK4）对全部目标均无可见窗，页面结果 0 行，与显式双载荷的
 * 同参 API 请求（14 窗）对照后被误登记为"提交的 targets 数组为空"；经 playwright 抓取
 * 实际请求体证实 targets 提交完整（2 目标），0 行的真实根因是缺省单对空载荷口径过窄
 * （俯仰 [-4,60] 为 0 窗主因，方位窗次之，均为缺省标准值而非缺陷参数）。
 * 修复语义：页面显式提交标准双载荷——对空载荷参数与后端缺省 defaultSpacePayload 逐字段
 * 相同（不改变既有对空口径），对地载荷为标准默认对地（俯仰 [-91,0] 等），使地面建筑与
 * 对地几何可见场景不再因缺对地载荷而必然 0 行；2.1 契约不变（payloads 为合法请求字段），
 * 本页仍不提供载荷编辑入口，单时刻验证次入口复用同一载荷口径。</p>
 */
import { computed, reactive, ref, shallowRef } from 'vue'
import { postApi } from '../api/client'
import { uploadBallisticFile } from '../api/ballisticFiles'
import { createDefaultPayload } from '../utils/standardPayload'
import { emptySpaceOrbit, spaceOrbitFields, validateSpaceOrbit } from '../utils/spaceOrbitInput'

/** 计算模式：windows=目标可见窗口计算（2.1 主入口）；instant=单时刻验证（2.5 次入口）。 */
const mode = ref('windows')
const form = reactive({
  startTime: '',
  endTime: '',
  durationSec: null,
  /** 结束输入方式：end=结束时间；duration=时长（秒）。对应后端 endTimeUtc/durationSec 二选一。 */
  endMode: 'end',
  propagationMode: 'J2_RK4',
})
const satelliteEntries = ref([])
/** 蓝方三类目标分组使用 reactive 数组：分组条目的补丁/移除在原数组上 splice，模板与脚本共用同一引用。 */
const satelliteTargets = reactive([])
const missileTargets = reactive([])
const groundTargets = reactive([])
const calculating = ref(false)
const error = ref('')
const result = shallowRef()
const instantResult = shallowRef()
let satelliteSequence = 0
let satelliteTargetSequence = 0
let missileTargetSequence = 0
let groundTargetSequence = 0

const satelliteRows = computed(() => (mode.value === 'windows' && result.value ? result.value.satellites : []))
const instantRows = computed(() => (mode.value === 'instant' && instantResult.value ? instantResult.value.results : []))
const hasInstantResult = computed(() => mode.value === 'instant' && instantResult.value != null)
const hasWindowResult = computed(() => mode.value === 'windows' && result.value != null)

/** 红方卫星添加：轨道走既有空间轨道空模板（默认六根数）。 */
function addSatellite() {
  satelliteSequence += 1
  satelliteEntries.value = [...satelliteEntries.value, {
    satelliteId: `RED-${satelliteSequence}`,
    name: `红方卫星${satelliteSequence}`,
    orbit: emptySpaceOrbit(),
  }]
}

function removeSatellite(index) {
  satelliteEntries.value = satelliteEntries.value.filter((item, n) => n !== index)
}

function patchSatellite(index, fields) {
  satelliteEntries.value = satelliteEntries.value.map((entry, n) => (n === index ? { ...entry, ...fields } : entry))
}

function patchSatelliteOrbit(index, field, value) {
  patchSatellite(index, { orbit: { ...satelliteEntries.value[index].orbit, [field]: value } })
}

/** 蓝方空间目标添加（propMode 由轨道类型派生，后端缺省 TLE）。 */
function addSatelliteTarget() {
  satelliteTargetSequence += 1
  satelliteTargets.push({
    targetId: `TS-${satelliteTargetSequence}`,
    name: `空间目标${satelliteTargetSequence}`,
    orbit: emptySpaceOrbit('TLE_SGP4'),
  })
}

/** 蓝方导弹目标添加：轨迹文件须上传取得 201 引用后才能提交 serverPath。 */
function addMissileTarget() {
  missileTargetSequence += 1
  missileTargets.push({
    targetId: `TM-${missileTargetSequence}`,
    name: `弹道导弹${missileTargetSequence}`,
    launchUtc: '',
    file: null,
    reference: null,
    uploading: false,
  })
}

/** 蓝方地面建筑添加：WGS84 经纬高。 */
function addGroundTarget() {
  groundTargetSequence += 1
  groundTargets.push({
    targetId: `TG-${groundTargetSequence}`,
    name: `地面建筑${groundTargetSequence}`,
    longitudeDeg: null,
    latitudeDeg: null,
    heightM: null,
  })
}

function removeEntry(list, index) {
  list.splice(index, 1)
}

function patchEntry(list, index, fields) {
  list.splice(index, 1, { ...list[index], ...fields })
}

/** 导弹轨迹上传：复用既有弹道文件服务 201 引用；失败在分组内提示，不阻塞其它目标。 */
async function uploadTrajectory(entry, file) {
  if (entry.uploading || !file.raw) return
  patchEntry(missileTargets, missileTargets.indexOf(entry), { uploading: true })
  try {
    const reference = await uploadBallisticFile(file.raw)
    if (!missileTargets.includes(entry)) return
    patchEntry(missileTargets, missileTargets.indexOf(entry), { reference, file: file.name })
  } catch (failure) {
    error.value = failure instanceof Error ? failure.message : '轨迹文件上传失败，请检查服务连接'
  } finally {
    if (missileTargets.includes(entry)) {
      patchEntry(missileTargets, missileTargets.indexOf(entry), { uploading: false })
    }
  }
}

/** 2.1 契约的轨道表示映射：KEPLER_6 → propMode=SIX_ELEMENTS + elements；TLE_SGP4 → propMode=TLE + tle。 */
function toPropModeOrbit(orbit, label) {
  const valid = validateSpaceOrbit(orbit)
  if (valid.modelType === 'TLE_SGP4') {
    return { propMode: 'TLE', tle: { line1: valid.line1, line2: valid.line2 }, label }
  }
  return {
    propMode: 'SIX_ELEMENTS',
    elements: {
      semiMajorAxisM: valid.semiMajorAxisM,
      eccentricity: valid.eccentricity,
      inclinationDeg: valid.inclinationDeg,
      raanDeg: valid.raanDeg,
      argumentOfPerigeeDeg: valid.argumentOfPerigeeDeg,
      meanAnomalyDeg: valid.meanAnomalyDeg,
      epochUtc: valid.epochUtc,
    },
    label,
  }
}

/**
 * STK06 缺陷1 修复：红方卫星的标准双载荷请求体。
 * 参数取共用编辑器的标准默认值（utils/standardPayload 的 createDefaultPayload）：
 * 对空载荷与 2.1 后端缺省 defaultSpacePayload 逐字段一致（距离 1000~4000 km、
 * 方位 (90,270]、俯仰 [-4,60]、ω 0.3、太阳 90°、启动 0.07），对地载荷为标准默认对地
 * （距离 1000~4000 km、方位不限、俯仰 [-91,0]、ω 1、太阳 45°）。载荷 ID 沿用后端
 * 缺省命名规则 `<satelliteId>-SPACE/-GROUND`，载荷名与后端缺省回填一致（对空/对地载荷）。
 */
function standardPayloadsRequest(satelliteId) {
  return [
    { payloadId: `${satelliteId}-SPACE`, payloadName: '对空载荷', ...createDefaultPayload('SPACE') },
    { payloadId: `${satelliteId}-GROUND`, payloadName: '对地载荷', ...createDefaultPayload('GROUND') },
  ]
}

function buildSatellitesRequest() {
  if (!satelliteEntries.value.length) throw new Error('请至少添加一颗红方卫星')
  return satelliteEntries.value.map((entry) => {
    const orbit = toPropModeOrbit(entry.orbit, `红方卫星 ${entry.satelliteId}`)
    return { satelliteId: entry.satelliteId, name: entry.name, propMode: orbit.propMode,
      payloads: standardPayloadsRequest(entry.satelliteId),
      ...(orbit.propMode === 'TLE' ? { tle: orbit.tle } : { elements: orbit.elements }) }
  })
}

function buildTargetsRequest() {
  const targets = []
  for (const entry of satelliteTargets) {
    const orbit = toPropModeOrbit(entry.orbit, `蓝方目标 ${entry.targetId}`)
    targets.push({ targetId: entry.targetId, name: entry.name, type: 'SATELLITE', propMode: orbit.propMode,
      ...(orbit.propMode === 'TLE' ? { tle: orbit.tle } : { elements: orbit.elements }) })
  }
  for (const entry of missileTargets) {
    if (!entry.reference || !entry.reference.serverPath) {
      throw new Error(`导弹目标 ${entry.targetId}：请先上传轨迹文件`)
    }
    if (!entry.launchUtc) throw new Error(`导弹目标 ${entry.targetId}：请填写发射时间`)
    targets.push({
      targetId: entry.targetId,
      name: entry.name,
      type: 'MISSILE',
      trajectoryPath: entry.reference.serverPath,
      launchTimeUtc: new Date(Date.parse(`${entry.launchUtc}Z`)).toISOString(),
    })
  }
  for (const entry of groundTargets) {
    const longitude = Number(entry.longitudeDeg)
    const latitude = Number(entry.latitudeDeg)
    const height = Number(entry.heightM)
    if (![longitude, latitude, height].every(Number.isFinite)) {
      throw new Error(`地面目标 ${entry.targetId}：请填写经度、纬度与高程`)
    }
    targets.push({
      targetId: entry.targetId,
      name: entry.name,
      type: 'GROUND',
      longitudeDeg: longitude,
      latitudeDeg: latitude,
      heightM: height,
    })
  }
  if (!targets.length) throw new Error('请至少添加一个蓝方目标')
  return targets
}

/** datetime-local 在本页表示 UTC 字面量，显式追加 Z 后转 ISO，避免按操作系统时区解释。 */
function startIso() {
  const ms = Date.parse(`${form.startTime}Z`)
  if (!Number.isFinite(ms)) throw new Error('请填写有效的 UTC 开始时间')
  return new Date(ms).toISOString()
}

/** 结束输入按 endMode 二选一：结束时间直接解析；时长由开始时刻加秒数推算。 */
function endIso(start) {
  if (form.endMode === 'duration') {
    const duration = Number(form.durationSec)
    if (!Number.isFinite(duration) || duration <= 0) throw new Error('时长须为正数（秒）')
    return new Date(Date.parse(start) + duration * 1000).toISOString()
  }
  const ms = Date.parse(`${form.endTime}Z`)
  if (!Number.isFinite(ms)) throw new Error('请填写有效的 UTC 结束时间')
  const end = new Date(ms).toISOString()
  if (Date.parse(end) <= Date.parse(start)) throw new Error('结束时间须晚于开始时间')
  return end
}

/** 提交计算：窗口模式调 2.1 visibility-windows；单时刻模式调 2.5 visibility-check。 */
async function compute() {
  if (calculating.value) return
  error.value = ''
  calculating.value = true
  try {
    const satellites = buildSatellitesRequest()
    const targets = buildTargetsRequest()
    if (mode.value === 'windows') {
      result.value = await postApi('/visibility-windows', {
        startTimeUtc: startIso(),
        endTimeUtc: endIso(startIso()),
        propagationMode: form.propagationMode,
        satellites,
        targets,
      })
    } else {
      instantResult.value = await postApi('/visibility-check', {
        simulationTimeUtc: startIso(),
        satellites,
        targets,
      })
    }
  } catch (failure) {
    error.value = failure.message || (mode.value === 'windows' ? '目标可见窗口计算失败' : '单时刻验证失败')
  } finally {
    calculating.value = false
  }
}

/** 次入口切换：同一输入表单复用，仅时间区与结果区随模式切换。 */
function switchMode(nextMode) {
  if (mode.value === nextMode) return
  mode.value = nextMode
  error.value = ''
}

/** 载荷类型输出为业务口径：SPACE 对空、GROUND 对地。 */
function payloadTypeText(type) {
  if (type === 'SPACE') return '对空'
  if (type === 'GROUND') return '对地'
  return type || '—'
}

/** 距离与角度允许为 null（视线零长、参考系退化等不可构造场景），统一渲染占位符。 */
function geometryText(value) {
  return value === null || value === undefined ? '—' : String(value)
}

function conditionText(condition) {
  return condition || '—'
}
</script>

<template>
  <section class="ballistic-workspace" aria-label="目标可见窗口计算" data-test="target-visibility-windows-view">
    <header class="ballistic-page-header">
      <h2>目标可见窗口计算</h2>
      <el-radio-group :value="mode" size="small" data-test="mode-switch" @input="switchMode">
        <el-radio-button label="windows">窗口计算</el-radio-button>
        <el-radio-button label="instant">单时刻验证</el-radio-button>
      </el-radio-group>
    </header>
    <div class="ballistic-workbench-grid">
      <div class="ballistic-input-column">
        <div class="ballistic-input-scroll">
          <fieldset class="ballistic-native-form ballistic-panel" data-test="red-satellite-panel">
            <legend>红方卫星</legend>
            <div>
              <div class="ballistic-actions">
                <el-button size="small" data-test="add-red-satellite" @click="addSatellite">新增红方卫星</el-button>
              </div>
              <p v-if="!satelliteEntries.length" class="ballistic-muted">至少添加一颗红方卫星（载荷按后端标准默认对空配置）。</p>
              <details v-for="(entry, index) in satelliteEntries" :key="entry.satelliteId" class="ballistic-payload-item" data-test="red-satellite-entry">
                <summary><strong>{{ entry.name }}</strong><span class="ballistic-muted">{{ entry.orbit.modelType === 'TLE_SGP4' ? 'TLE' : '六根数' }}</span></summary>
                <el-form label-position="top">
                  <div class="ballistic-field-grid">
                    <el-form-item label="名称"><el-input :value="entry.name" data-field="name" @input="patchSatellite(index, { name: $event })" /></el-form-item>
                    <el-form-item label="轨道类型（propMode）">
                      <el-select :value="entry.orbit.modelType" data-field="propMode"
                        @input="patchSatellite(index, { orbit: emptySpaceOrbit($event) })">
                        <el-option label="六根数（SIX_ELEMENTS）" value="KEPLER_6" />
                        <el-option label="TLE 两行根数（TLE）" value="TLE_SGP4" />
                      </el-select>
                    </el-form-item>
                  </div>
                  <template v-if="entry.orbit.modelType === 'KEPLER_6'">
                    <div class="ballistic-field-grid ballistic-search-fields">
                      <el-form-item v-for="[field, label] in spaceOrbitFields" :key="field" :label="label">
                        <el-input type="number" step="any" :value="entry.orbit[field] ?? ''" :data-field="field"
                          @input="patchSatelliteOrbit(index, field, $event === '' ? null : Number($event))" />
                      </el-form-item>
                    </div>
                    <el-form-item label="历元 UTC">
                      <el-input :value="entry.orbit.epochUtc" data-field="epochUtc" placeholder="2026-07-01T10:00:00Z"
                        @input="patchSatelliteOrbit(index, 'epochUtc', $event)" />
                    </el-form-item>
                  </template>
                  <template v-else>
                    <el-form-item label="TLE 第一行"><el-input :value="entry.orbit.line1" data-field="line1" @input="patchSatelliteOrbit(index, 'line1', $event)" /></el-form-item>
                    <el-form-item label="TLE 第二行"><el-input :value="entry.orbit.line2" data-field="line2" @input="patchSatelliteOrbit(index, 'line2', $event)" /></el-form-item>
                  </template>
                </el-form>
                <el-button size="small" @click="removeSatellite(index)">移除卫星</el-button>
              </details>
            </div>
          </fieldset>

          <fieldset class="ballistic-native-form ballistic-panel" data-test="blue-target-panel">
            <legend>蓝方目标</legend>
            <div>
              <div class="ballistic-actions">
                <el-button size="small" data-test="add-satellite-target" @click="addSatelliteTarget">添加空间目标</el-button>
                <el-button size="small" data-test="add-missile-target" @click="addMissileTarget">添加弹道导弹</el-button>
                <el-button size="small" data-test="add-ground-target" @click="addGroundTarget">添加地面建筑</el-button>
              </div>
              <p v-if="!satelliteTargets.length && !missileTargets.length && !groundTargets.length" class="ballistic-muted">
                按三类分组添加至少一个蓝方目标。
              </p>
              <details v-for="(entry, index) in satelliteTargets" :key="entry.targetId" class="ballistic-payload-item" data-test="blue-satellite-entry">
                <summary><strong>{{ entry.name }}</strong><span class="ballistic-muted">空间目标 · {{ entry.orbit.modelType === 'TLE_SGP4' ? 'TLE' : '六根数' }}</span></summary>
                <el-form label-position="top">
                  <div class="ballistic-field-grid">
                    <el-form-item label="名称"><el-input :value="entry.name" @input="patchEntry(satelliteTargets, index, { name: $event })" /></el-form-item>
                    <el-form-item label="轨道类型（propMode，缺省 TLE）">
                      <el-select :value="entry.orbit.modelType"
                        @input="patchEntry(satelliteTargets, index, { orbit: emptySpaceOrbit($event) })">
                        <el-option label="TLE 两行根数（TLE）" value="TLE_SGP4" />
                        <el-option label="六根数（SIX_ELEMENTS）" value="KEPLER_6" />
                      </el-select>
                    </el-form-item>
                  </div>
                  <template v-if="entry.orbit.modelType === 'KEPLER_6'">
                    <div class="ballistic-field-grid ballistic-search-fields">
                      <el-form-item v-for="[field, label] in spaceOrbitFields" :key="field" :label="label">
                        <el-input type="number" step="any" :value="entry.orbit[field] ?? ''" :data-field="field"
                          @input="patchEntry(satelliteTargets, index, { orbit: { ...entry.orbit, [field]: $event === '' ? null : Number($event) } })" />
                      </el-form-item>
                    </div>
                    <el-form-item label="历元 UTC">
                      <el-input :value="entry.orbit.epochUtc" placeholder="2026-07-01T10:00:00Z"
                        @input="patchEntry(satelliteTargets, index, { orbit: { ...entry.orbit, epochUtc: $event } })" />
                    </el-form-item>
                  </template>
                  <template v-else>
                    <el-form-item label="TLE 第一行"><el-input :value="entry.orbit.line1" data-field="line1" @input="patchEntry(satelliteTargets, index, { orbit: { ...entry.orbit, line1: $event } })" /></el-form-item>
                    <el-form-item label="TLE 第二行"><el-input :value="entry.orbit.line2" data-field="line2" @input="patchEntry(satelliteTargets, index, { orbit: { ...entry.orbit, line2: $event } })" /></el-form-item>
                  </template>
                </el-form>
                <el-button size="small" @click="removeEntry(satelliteTargets, index)">移除目标</el-button>
              </details>
              <details v-for="(entry, index) in missileTargets" :key="entry.targetId" class="ballistic-payload-item" data-test="blue-missile-entry">
                <summary><strong>{{ entry.name }}</strong><span class="ballistic-muted">弹道导弹 · {{ entry.reference ? entry.file : '未上传轨迹' }}</span></summary>
                <el-form label-position="top">
                  <div class="ballistic-field-grid">
                    <el-form-item label="名称"><el-input :value="entry.name" @input="patchEntry(missileTargets, index, { name: $event })" /></el-form-item>
                    <el-form-item label="发射时间（UTC）">
                      <el-input type="datetime-local" step="1" :value="entry.launchUtc" data-field="launchUtc"
                        @input="patchEntry(missileTargets, index, { launchUtc: $event })" />
                    </el-form-item>
                  </div>
                  <el-form-item label="轨迹文件">
                    <el-upload action="" :auto-upload="false" :show-file-list="false" accept=".csv"
                      :disabled="entry.uploading" :on-change="(file) => uploadTrajectory(entry, file)">
                      <el-button size="small" :loading="entry.uploading">{{ entry.reference ? '重新上传轨迹' : '上传轨迹文件' }}</el-button>
                    </el-upload>
                    <span v-if="entry.reference" class="ballistic-muted">已上传：{{ entry.file }}</span>
                  </el-form-item>
                </el-form>
                <el-button size="small" @click="removeEntry(missileTargets, index)">移除目标</el-button>
              </details>
              <details v-for="(entry, index) in groundTargets" :key="entry.targetId" class="ballistic-payload-item" data-test="blue-ground-entry">
                <summary><strong>{{ entry.name }}</strong><span class="ballistic-muted">地面建筑</span></summary>
                <el-form label-position="top">
                  <el-form-item label="名称"><el-input :value="entry.name" @input="patchEntry(groundTargets, index, { name: $event })" /></el-form-item>
                  <div class="ballistic-field-grid ballistic-search-fields">
                    <el-form-item label="经度（°）"><el-input type="number" step="any" :value="entry.longitudeDeg ?? ''" @input="patchEntry(groundTargets, index, { longitudeDeg: $event === '' ? null : Number($event) })" /></el-form-item>
                    <el-form-item label="纬度（°）"><el-input type="number" step="any" :value="entry.latitudeDeg ?? ''" @input="patchEntry(groundTargets, index, { latitudeDeg: $event === '' ? null : Number($event) })" /></el-form-item>
                    <el-form-item label="椭球高（m）"><el-input type="number" step="any" :value="entry.heightM ?? ''" @input="patchEntry(groundTargets, index, { heightM: $event === '' ? null : Number($event) })" /></el-form-item>
                  </div>
                </el-form>
                <el-button size="small" @click="removeEntry(groundTargets, index)">移除目标</el-button>
              </details>
            </div>
          </fieldset>

          <fieldset class="ballistic-native-form ballistic-panel" data-test="time-gear-panel">
            <legend>{{ mode === 'windows' ? '计算时间与外推档位' : '验证时刻与外推档位' }}</legend>
            <div>
              <el-form label-position="top">
                <el-form-item label="开始时间（UTC）">
                  <el-input v-model="form.startTime" type="datetime-local" step="1" data-test="start-time" />
                </el-form-item>
                <template v-if="mode === 'windows'">
                  <el-form-item label="结束输入方式">
                    <el-radio-group v-model="form.endMode" data-test="end-mode">
                      <el-radio label="end">结束时间</el-radio>
                      <el-radio label="duration">时长（秒）</el-radio>
                    </el-radio-group>
                  </el-form-item>
                  <el-form-item v-if="form.endMode === 'end'" label="结束时间（UTC）">
                    <el-input v-model="form.endTime" type="datetime-local" step="1" data-test="end-time" />
                  </el-form-item>
                  <el-form-item v-else label="时长（秒）">
                    <el-input v-model.number="form.durationSec" type="number" step="1" data-test="duration-sec" />
                  </el-form-item>
                </template>
                <p v-else class="ballistic-muted">单时刻验证使用开始时刻作为仿真时刻，调 2.5 接口逐行判定。</p>
                <el-form-item label="外推档位（缺省 J2 RK4）">
                  <el-select v-model="form.propagationMode" data-test="propagation-mode">
                    <el-option label="J2 RK4（缺省）" value="J2_RK4" />
                    <el-option label="二体解析（M1）" value="TWO_BODY" />
                    <el-option label="高保真数值积分（M1）" value="HIGH_FIDELITY" />
                  </el-select>
                </el-form-item>
              </el-form>
            </div>
          </fieldset>
        </div>
        <div class="ballistic-compute-bar">
          <span>{{ satelliteEntries.length }} 颗红方卫星 · {{ satelliteTargets.length + missileTargets.length + groundTargets.length }} 个蓝方目标</span>
          <el-button type="primary" :loading="calculating" data-test="compute-target-windows" @click="compute">
            {{ mode === 'windows' ? '计算可见窗口' : '验证当前时刻' }}
          </el-button>
        </div>
      </div>
      <aside class="ballistic-results-column ballistic-panel" aria-label="目标可见窗口计算结果" :aria-busy="String(calculating)">
        <div class="ballistic-section-heading">
          <h3>{{ mode === 'windows' ? '窗口结果' : '单时刻判定结果' }}</h3>
          <span v-if="mode === 'windows' && result" class="ballistic-muted" data-test="windows-metadata">
            {{ result.propagationMode }} · {{ result.startTimeUtc }} ~ {{ result.endTimeUtc }}
          </span>
          <span v-if="mode === 'instant' && instantResult" class="ballistic-muted" data-test="instant-metadata">
            验证时刻：{{ instantResult.simulationTimeUtc }}
          </span>
        </div>
        <p v-if="error" class="ballistic-error" role="alert" data-test="compute-error">{{ error }}</p>
        <div v-else-if="calculating" class="ballistic-empty-state" role="status">
          <h3>{{ mode === 'windows' ? '正在计算可见窗口' : '正在验证当前时刻' }}</h3>
        </div>
        <template v-else-if="hasWindowResult">
          <!-- 行头卫星列表：名称/目标数量/观测总时长；行展开详情表：目标/载荷类型/起止/时长。 -->
          <el-table :data="satelliteRows" row-key="satelliteId" size="small" data-test="windows-result-table">
            <el-table-column type="expand">
              <template #default="scope">
                <el-table v-if="scope.row.windows.length" :data="scope.row.windows" size="small" data-test="window-detail-table">
                  <el-table-column prop="targetName" label="目标名称" min-width="110" />
                  <el-table-column label="载荷类型" width="90">
                    <template #default="inner">{{ payloadTypeText(inner.row.payloadType) }}</template>
                  </el-table-column>
                  <el-table-column prop="startTimeUtc" label="开始（UTC）" min-width="150" />
                  <el-table-column prop="endTimeUtc" label="结束（UTC）" min-width="150" />
                  <el-table-column label="时长（秒）" width="110" align="right">
                    <template #default="inner">{{ inner.row.durationSec }}</template>
                  </el-table-column>
                </el-table>
                <p v-else class="ballistic-muted" data-test="empty-satellite-windows">该卫星在计算时段内没有可见窗口。</p>
              </template>
            </el-table-column>
            <el-table-column prop="satelliteName" label="卫星" min-width="120" />
            <el-table-column prop="targetCount" label="目标数量" width="90" align="right" />
            <el-table-column label="观测总时长（秒）" width="150" align="right">
              <template #default="scope">{{ scope.row.totalVisibleDurationSec }}</template>
            </el-table-column>
            <el-table-column label="窗口数" width="90" align="right">
              <template #default="scope">{{ scope.row.windows.length }}</template>
            </el-table-column>
          </el-table>
        </template>
        <template v-else-if="hasInstantResult">
          <!-- 2.5 逐行判定输出：列与 3.1 工作台验证块一致。 -->
          <el-table :data="instantRows" size="small" max-height="520" data-test="instant-result-table">
            <el-table-column prop="satelliteName" label="卫星" min-width="100" />
            <el-table-column label="载荷" width="72">
              <template #default="scope">{{ payloadTypeText(scope.row.payloadType) }}</template>
            </el-table-column>
            <el-table-column prop="targetName" label="目标" min-width="100" />
            <el-table-column label="距离d（米）" min-width="110" align="right">
              <template #default="scope">{{ geometryText(scope.row.distanceM) }}</template>
            </el-table-column>
            <el-table-column label="α（度）" width="95" align="right">
              <template #default="scope">{{ geometryText(scope.row.alphaDeg) }}</template>
            </el-table-column>
            <el-table-column label="λ（度）" width="95" align="right">
              <template #default="scope">{{ geometryText(scope.row.azimuthDeg) }}</template>
            </el-table-column>
            <el-table-column label="E（度）" width="95" align="right">
              <template #default="scope">{{ geometryText(scope.row.elevationDeg) }}</template>
            </el-table-column>
            <el-table-column label="θ（度）" width="95" align="right">
              <template #default="scope">{{ geometryText(scope.row.sunAvoidanceAngleDeg) }}</template>
            </el-table-column>
            <el-table-column label="ω（度/秒）" width="105" align="right">
              <template #default="scope">{{ geometryText(scope.row.lineOfSightRateDegPerSec) }}</template>
            </el-table-column>
            <el-table-column label="判定" width="80">
              <template #default="scope">
                <el-tag :type="scope.row.visible ? 'success' : 'danger'" size="small">
                  {{ scope.row.visible ? '可见' : '不可见' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="首个未满足条件" min-width="130">
              <template #default="scope">{{ conditionText(scope.row.firstFailedCondition) }}</template>
            </el-table-column>
          </el-table>
        </template>
        <div v-else class="ballistic-empty-state">
          <h3>{{ mode === 'windows' ? '等待计算' : '等待验证' }}</h3>
          <p>{{ mode === 'windows' ? '添加红方卫星与蓝方目标、填写计算时间后，点击“计算可见窗口”。' : '复用左侧输入表单，将开始时刻作为仿真时刻进行单时刻可见性验证。' }}</p>
        </div>
      </aside>
    </div>
  </section>
</template>
