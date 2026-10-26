import { computed, onScopeDispose, reactive, ref, shallowRef, watch } from 'vue'
import { catalogApi, errorText } from '../../api/catalog'
import type { CatalogBatch, ImportOptions } from '../../api/catalog'
import { canCommit } from './catalogRules'
type ImportApi = Pick<typeof catalogApi, 'upload' | 'getBatch' | 'validate' | 'commit'>
/** 一个向导会话只对应一份原文件和选项。代次保护迟到响应，上传/提交键独立且失败重试复用。 */
export function useCatalogImport(api: ImportApi = catalogApi, changed: () => void = () => {}) {
  const options = reactive<ImportOptions>({ catalogType: 'SATELLITE', format: 'JSON', mode: 'UPSERT', defaultBelong: '', sourceNote: '' })
  const file = shallowRef<File | null>(null), batch = shallowRef<CatalogBatch | null>(null)
  const step = ref(0), busy = ref(false), error = ref('')
  const uploadKey = ref(crypto.randomUUID()), commitKey = ref(crypto.randomUUID())
  const confirmation = reactive({ reason: '', confirmText: '', checked: false, allowWarnings: false })
  let generation = 0, timer: ReturnType<typeof setTimeout> | undefined, disposed = false
  const notifiedBatches = new Set<string>()
  function stop() { clearTimeout(timer); timer = undefined }
  function invalidate() {
    generation++; stop(); batch.value = null; step.value = 0; busy.value = false; error.value = ''
    uploadKey.value = crypto.randomUUID(); commitKey.value = crypto.randomUUID()
    Object.assign(confirmation, { reason: '', confirmText: '', checked: false, allowWarnings: false })
  }
  watch([file, () => ({ ...options })], invalidate, { flush: 'sync' })
  watch(() => [confirmation.reason, confirmation.confirmText, confirmation.allowWarnings], () => { commitKey.value = crypto.randomUUID() }, { flush: 'sync' })
  const current = (token: number) => !disposed && generation === token
  function apply(value: CatalogBatch, token: number) {
    if (!current(token)) return
    batch.value = value
    // 提交返回、网络失败后的重读及轮询共用成功确认；每个真实批次只通知一次父级刷新。
    if (value.status === 'COMMITTED' && !notifiedBatches.has(value.batchId)) { notifiedBatches.add(value.batchId); changed() }
    if (['UPLOADED', 'PARSING', 'PARSED', 'VALIDATING'].includes(value.status)) timer = setTimeout(() => { void resume() }, 1000)
  }
  async function perform(action: () => Promise<CatalogBatch>, advance = false) {
    const token = generation
    stop(); error.value = ''; busy.value = true
    try { const value = await action(); if (current(token)) { apply(value, token); if (advance) step.value = 1 } }
    catch (e) { if (current(token)) error.value = errorText(e) }
    finally { if (current(token)) busy.value = false }
  }
  async function start() {
    if (busy.value) return
    if (batch.value) { step.value = 1; return }
    if (!file.value) { error.value = '请选择目录文件'; return }
    await perform(() => api.upload(file.value!, { ...options }, uploadKey.value), true)
  }
  async function resume() { if (batch.value && !busy.value) await perform(() => api.getBatch(batch.value!.batchId)) }
  async function revalidate() {
    if (!batch.value || busy.value) return
    confirmation.checked = false; confirmation.allowWarnings = false; commitKey.value = crypto.randomUUID()
    await perform(() => api.validate(batch.value!.batchId)); step.value = 2
  }
  const ready = computed(() => canCommit(batch.value, confirmation) && !busy.value)
  async function submit() {
    if (!ready.value || !batch.value) return
    const before = batch.value
    await perform(() => api.commit(before.batchId, { confirmText: confirmation.confirmText, reason: confirmation.reason, allowWarnings: confirmation.allowWarnings, expectedVersion: before.version, baseCatalogVersion: before.baseCatalogVersion }, commitKey.value))
  }
  onScopeDispose(() => { disposed = true; generation++; stop() })
  return { options, file, batch, step, busy, error, uploadKey, confirmation, ready, start, resume, revalidate, submit, invalidate }
}
