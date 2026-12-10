import { beforeEach, describe, expect, it, vi } from 'vitest'

import { exportReport, getReportTemplates, saveReportTemplates } from '@/api/report'
import { request } from '@/api/http'
import { ApiError } from '@/api/result'
import { downloadBlob } from '@/utils/downloadBlob'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('报表模板与导出', () => {
  beforeEach(() => requestMock.mockReset())

  it('适配模板真实字段并使用覆盖式保存', async () => {
    const line = { id: 21, reportCode: 'INCOME_STATEMENT', lineCode: 'operatingRevenue', lineName: '营业收入', subjectCodes: '6001,6051', sort: 1, status: 1 }
    requestMock.mockResolvedValueOnce([line])
    await expect(getReportTemplates()).resolves.toEqual([line])
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/report/templates', method: 'GET', params: { reportCode: 'INCOME_STATEMENT' } })

    requestMock.mockResolvedValueOnce(1)
    await expect(saveReportTemplates('INCOME_STATEMENT', [line])).resolves.toBe(1)
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/report/templates/INCOME_STATEMENT', method: 'PUT', data: [line] })
  })

  it('按 Blob 请求 CSV 并保留文件内容', async () => {
    const blob = new Blob(['\ufeff项目,金额\n营业收入,0.00'], { type: 'text/csv;charset=UTF-8' })
    requestMock.mockResolvedValue(blob)
    await expect(exportReport('income-statement', '202603')).resolves.toBe(blob)
    expect(requestMock).toHaveBeenCalledWith({ url: '/report/export/income-statement', method: 'GET', params: { period: '202603' }, responseType: 'blob' })
  })

  it('拒绝把业务错误 JSON 当作 CSV 下载', async () => {
    const blob = new Blob([JSON.stringify({ resultCode: -1, errorCode: '88888', errorInfo: '导出失败', data: null })], { type: 'application/json' })
    requestMock.mockResolvedValue(blob)
    await expect(exportReport('cash-flow', '202603')).rejects.toEqual(expect.objectContaining<Partial<ApiError>>({ message: '导出失败', errorCode: '88888' }))
  })

  it('通过浏览器对象 URL 下载 Blob', async () => {
    vi.useFakeTimers()
    const create = vi.fn(() => 'blob:test-report')
    const revoke = vi.fn()
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke }))
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    downloadBlob(new Blob(['test'], { type: 'text/csv' }), 'report.csv')
    expect(create).toHaveBeenCalled()
    expect(click).toHaveBeenCalled()
    await vi.runAllTimersAsync()
    expect(revoke).toHaveBeenCalledWith('blob:test-report')
    click.mockRestore()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })
})
