<script setup lang="ts">
/** 按卫星编辑长期载荷；加载与保存状态来自父级，对空与对地字段按原接口回显。 */
import { ref, watch } from 'vue'
import StandardPayloadEditor from './StandardPayloadEditor.vue'
import { validateStandardPayload } from '../utils/standardPayload'
import type { PayloadProfileConfiguration, PayloadProfilesResponse, PayloadType, Satellite } from '../api/types'

defineOptions({ name: 'SatellitePayloadPanel' })

const props = defineProps<{
  satellites: Satellite[]
  configurations: Record<number, PayloadProfilesResponse | undefined>
  forms: Record<number, PayloadProfileConfiguration>
  loadingSatelliteIds: number[]
  savingSatelliteId: number | null
  saveAllowed?: boolean
}>()

const emit = defineEmits<{
  save: [satelliteId: number]
  selectType: [satelliteId: number, payloadType: PayloadType]
}>()

/** 当前展开的卫星载荷配置项；未配置的卫星默认展开，便于直接补全参数。 */
const activeSatelliteIds = ref<number[]>([])

watch(() => [props.satellites, props.configurations] as const, () => {
  const validIds = new Set(props.satellites.map((satellite) => satellite.id))
  const kept = activeSatelliteIds.value.filter((id) => validIds.has(id))
  const unconfigured = props.satellites
    .filter((satellite) => !isConfigured(satellite.id))
    .map((satellite) => satellite.id)
  activeSatelliteIds.value = [...new Set([...kept, ...unconfigured])]
}, { immediate: true, deep: true })

/** 返回某颗任务卫星的当前载荷配置状态；尚未读取完成时视为未配置。 */
function configurationFor(satelliteId: number): PayloadProfilesResponse {
  return props.configurations[satelliteId] ?? { activePayloadType: null, profiles: [] }
}

/** 活动类型代表当前参与规划的配置；只要存在任一 profile 即表示卫星已完成至少一类长期配置。 */
function isConfigured(satelliteId: number): boolean {
  return configurationFor(satelliteId).profiles.length > 0
}

/** 判断当前卫星的持久化载荷配置是否仍在读取。 */
function isLoading(satelliteId: number): boolean {
  return props.loadingSatelliteIds.includes(satelliteId)
}

/**
 * 旧版本的对地记录只有天底锥角，无法映射为统一姿态窗口。它仍可查看但不能静默沿用，
 * 因此前端在用户切换到该配置时明确提示重新核对并保存完整参数。
 */
function isLegacyGroundProfile(satelliteId: number): boolean {
  const form = props.forms[satelliteId]
  return form?.payloadType === 'GROUND'
    && configurationFor(satelliteId).profiles.some((profile) =>
      profile.payloadType === 'GROUND' && profile.legacyGroundProfile === true)
}

</script>

<template>
  <el-card shadow="never" class="planning-card payload-panel">
    <template #header><div class="compact-card-header"><h2>卫星载荷</h2><el-tag type="info">长期配置</el-tag></div></template>
    <el-empty v-if="satellites.length === 0" :image-size="42" description="选择任务卫星后配置载荷" />
    <el-collapse v-else v-model="activeSatelliteIds" class="payload-config-list">
      <el-collapse-item v-for="satellite in satellites" :key="satellite.id" :name="satellite.id" class="payload-config-item">
        <template #title>
          <div class="payload-config-title">
            <strong>{{ satellite.name }}</strong>
            <el-tag v-if="isLoading(satellite.id)" type="info" effect="plain">读取中</el-tag>
            <el-tag v-else :type="isConfigured(satellite.id) ? 'success' : 'warning'" effect="plain">
              {{ isConfigured(satellite.id) ? `已配置，活动：${configurationFor(satellite.id).activePayloadType === 'GROUND' ? '对地' : '对空'}` : '未配置' }}
            </el-tag>
          </div>
        </template>
        <el-alert
          v-if="isLegacyGroundProfile(satellite.id)"
          title="该对地载荷为历史天底锥角格式，请按完整统一参数核对后重新保存。"
          type="warning"
          :closable="false"
          show-icon
        />
        <StandardPayloadEditor
          :model-value="forms[satellite.id]"
          :disabled="isLoading(satellite.id) || savingSatelliteId === satellite.id"
          @update:model-value="forms[satellite.id] = $event"
          @select-type="emit('selectType', satellite.id, $event)"
        />
        <p v-if="!saveAllowed" role="status">当前身份仅可查看载荷，保存权限未开放。</p>
        <div class="payload-action"><span>对空与对地配置独立保存；保存的类型会成为后续规划的活动载荷</span><el-button :data-test="`save-payload-${satellite.id}`" type="primary" size="small" :loading="savingSatelliteId === satellite.id" :disabled="!saveAllowed || isLoading(satellite.id) || validateStandardPayload(forms[satellite.id]).length > 0" @click="emit('save', satellite.id)">保存并启用</el-button></div>
      </el-collapse-item>
    </el-collapse>
  </el-card>
</template>
