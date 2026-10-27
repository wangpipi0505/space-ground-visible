/** 新目录边界独立于旧计算接口：十进制与版本按响应原样保存，绝不经过Number再发回。 */
export type CatalogType = 'SATELLITE' | 'TARGET' | 'STATION'
export type Exact = string | number
export type Snapshot = Record<string, unknown>
export interface Capabilities {
  enabled: boolean; readAllowed: boolean; writeAllowed: boolean; deleteAllowed: boolean
  legacyPayloadWriteAllowed: boolean; identityMode: string; operatorName: string | null
  maxFileSizeBytes: number; maxRows: number
}
export interface Issue { level: string; field?: string; code?: string; message: string }
export interface CatalogBatch {
  batchId: string; catalogType: CatalogType; status: string; version: Exact; baseCatalogVersion: Exact
  totalRows: number; errorRows: number; warnRows: number; validRows?: number; insertRows?: number; updateRows?: number; unchangedRows?: number; deleteRows?: number
  format?: string; mode?: string; fileName?: string; fileSha256?: string; fileSize?: number
  committedCatalogVersion?: Exact; rollbackOf?: string; createdAt?: string; operatorName?: string; sourceNote?: string; issues?: Issue[]
}
export interface CatalogItem extends Snapshot { catalogKey: string; rowVersion: Exact; catalogVersion?: Exact; id?: Exact; name?: string; deleted?: boolean; modelType?: string }
export interface ImportRow { rowNo: number; catalogKey?: string; action: string; status: string; raw?: Snapshot; normalized?: Snapshot; before?: Snapshot | null; after?: Snapshot | null; errors?: Issue[]; changedFields?: string[]; clearedFields?: string[] }
export interface Change { id: Exact; catalogType: CatalogType; catalogKey: string; action: string; batchId: string; operatorName: string; reason: string; createdAt: string; before?: Snapshot; after?: Snapshot; changedFields?: string[] }
export interface CatalogPage<T> { total: number; pageNumber: number; pageSize: number; records: T[]; catalogVersion?: Exact }
export interface ImportOptions { catalogType: CatalogType; format: string; mode: string; defaultBelong: string; sourceNote: string }
export interface EditRequest { patch: Snapshot; expectedRowVersion: Exact; reason: string; allowWarnings?: boolean }
export interface CommitRequest { confirmText: string; reason: string; allowWarnings: boolean; expectedVersion: Exact; baseCatalogVersion: Exact }
export interface RollbackRequest { confirmText: string; reason: string; expectedVersion: Exact; expectedCatalogVersion: Exact }
export type Query = Record<string, string | number | boolean | undefined>
const root = `${(import.meta.env.VITE_API_BASE_URL?.trim() || '/api/v1/space').replace(/\/$/, '')}/catalog`
export const catalogPaths = { SATELLITE: 'satellites', TARGET: 'targets', STATION: 'stations' } as const
export const catalogLabels = { SATELLITE: '卫星', TARGET: '目标', STATION: '地面站' } as const
export class CatalogError extends Error {
  public readonly status: number
  public readonly code: string
  public readonly requestId: string
  public readonly conflictKeys: string[]
  constructor(status: number, code: string, message: string, requestId = '', conflictKeys: string[] = []) {
    super(message); this.status = status; this.code = code; this.requestId = requestId; this.conflictKeys = conflictKeys
  }
}
/** 保留服务端冲突上下文；网络及非JSON失败同样向页面抛出，不能假装空页成功。 */
async function response(path: string, init: RequestInit = {}): Promise<Response> {
  const result = await fetch(root + path, init)
  if (!result.ok) {
    const body = await result.json().catch(() => ({}))
    throw new CatalogError(result.status, body.code || 'HTTP_ERROR', body.error || `请求失败（HTTP ${result.status}）`, body.requestId, body.conflictKeys)
  }
  return result
}
function query(params: Query = {}): string {
  const values = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) if (value !== undefined && value !== '') values.set(key, String(value))
  return values.size ? `?${values}` : ''
}
async function json<T>(path: string, method = 'GET', body?: unknown, key?: string): Promise<T> {
  const headers: Record<string, string> = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  if (key) headers['Idempotency-Key'] = key
  return (await response(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })).json()
}
const itemPath = (type: CatalogType, key?: string) => `/items/${catalogPaths[type]}${key === undefined ? '' : `/${encodeURIComponent(key)}`}`
/** 下载使用服务器固定附件名，Blob URL完成点击后释放，不暴露运行目录。 */
async function download(path: string, fallback: string): Promise<void> {
  const result = await response(path)
  const url = URL.createObjectURL(await result.blob())
  const anchor = document.createElement('a')
  anchor.href = url; anchor.download = /filename="?([^";]+)/.exec(result.headers.get('Content-Disposition') || '')?.[1] || fallback
  document.body.append(anchor); anchor.click(); anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
export const catalogApi = {
  capabilities: () => json<Capabilities>('/capabilities'),
  items: (type: CatalogType, params: Query = {}) => json<CatalogPage<CatalogItem>>(itemPath(type) + query(params)),
  item: (type: CatalogType, key: string) => json<CatalogItem>(itemPath(type, key) + '?includeDeleted=true'),
  edit: (type: CatalogType, key: string, body: EditRequest) => json<CatalogItem>(itemPath(type, key), 'PUT', body),
  remove: (type: CatalogType, key: string, body: { confirmText: string; reason: string; expectedRowVersion: Exact }) => json<CatalogItem>(itemPath(type, key), 'DELETE', body),
  restore: (type: CatalogType, key: string, body: { reason: string; expectedRowVersion: Exact }) => json<CatalogItem>(itemPath(type, key) + '/restore', 'POST', body),
  history: (params: Query = {}) => json<CatalogPage<CatalogBatch>>('/imports' + query(params)),
  getBatch: (id: string) => json<CatalogBatch>(`/imports/${encodeURIComponent(id)}`),
  rows: (id: string, params: Query = {}) => json<CatalogPage<ImportRow>>(`/imports/${encodeURIComponent(id)}/rows` + query(params)),
  changes: (params: Query = {}) => json<CatalogPage<Change>>('/changes' + query(params)),
  validate: (id: string) => json<CatalogBatch>(`/imports/${encodeURIComponent(id)}/validate`, 'POST'),
  commit: (id: string, body: CommitRequest, key: string) => json<CatalogBatch>(`/imports/${encodeURIComponent(id)}/commit`, 'POST', body, key),
  rollback: (id: string, body: RollbackRequest) => json<CatalogBatch>(`/imports/${encodeURIComponent(id)}/rollback`, 'POST', body),
  async upload(file: File, options: ImportOptions, key: string): Promise<CatalogBatch> {
    const body = new FormData(); body.set('file', file)
    for (const [name, value] of Object.entries(options)) if (value !== '') body.set(name, value)
    return (await response('/imports', { method: 'POST', body, headers: { 'Idempotency-Key': key } })).json()
  },
  template: (catalogType: CatalogType, format: string) => download('/imports/template' + query({ catalogType, format }), format === 'EXCEL' ? 'catalog-template.xlsx' : 'catalog-template.csv'),
  errors: (id: string) => download(`/imports/${encodeURIComponent(id)}/errors.csv`, 'catalog-errors.csv'),
}
export function errorText(error: unknown): string {
  return error instanceof CatalogError ? `${error.message} [${error.code}]${error.requestId ? ` 请求号：${error.requestId}` : ''}${error.conflictKeys.length ? ` 冲突键：${error.conflictKeys.join('、')}` : ''}` : error instanceof Error ? error.message : '目录请求失败，请重试'
}
