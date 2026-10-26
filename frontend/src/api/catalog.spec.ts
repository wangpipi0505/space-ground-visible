import { describe, expect, it, vi, afterEach } from 'vitest'
import { catalogApi, CatalogError } from './catalog'
afterEach(() => vi.unstubAllGlobals())
describe('目录HTTP合同', () => {
  it('冲突保留requestId/conflictKeys，并保留精确请求值', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response(JSON.stringify({ code: 'CATALOG_VERSION_CONFLICT', error: '版本冲突', requestId: 'request-1', conflictKeys: ['key-a'] }), { status: 409 }))
    vi.stubGlobal('fetch', fetcher)
    const error = await catalogApi.edit('SATELLITE', '键/1', { patch: { semiMajorAxisKm: '9007199254740.993123456' }, expectedRowVersion: '9007199254740993', reason: '已核对本次目录编辑差异' }).catch(e => e)
    expect(error).toBeInstanceOf(CatalogError)
    expect(error).toMatchObject({ status: 409, requestId: 'request-1', conflictKeys: ['key-a'] })
    expect(fetcher.mock.calls[0]![0]).toContain('/catalog/items/satellites/%E9%94%AE%2F1')
    expect(JSON.parse(fetcher.mock.calls[0]![1].body)).toMatchObject({ expectedRowVersion: '9007199254740993', patch: { semiMajorAxisKm: '9007199254740.993123456' } })
  })
  it('上传原文件不更改字节，幂等头及严格类型映射', async () => {
    const fetcher = vi.fn().mockResolvedValue(new Response('{}', { status: 202 }))
    vi.stubGlobal('fetch', fetcher)
    const file = new File(['原文件'], '目录.csv')
    await catalogApi.upload(file, { catalogType: 'TARGET', format: 'CSV', mode: 'UPDATE_ONLY', defaultBelong: '', sourceNote: '来源' }, 'upload-key')
    const options = fetcher.mock.calls[0]![1]
    expect(options.headers['Idempotency-Key']).toBe('upload-key')
    expect(options.body.get('file')).toBe(file)
    expect(options.body.get('catalogType')).toBe('TARGET')
    expect(options.body.has('defaultBelong')).toBe(false)
  })
})
