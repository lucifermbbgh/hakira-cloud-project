import { beforeEach, describe, expect, it, vi } from 'vitest'

import { exportReport, getBudgetExecution, getBudgetVariance, getReportCoverage, getReportExportLogs, renderReport } from '@/api/report'
import { request } from '@/api/http'
import { downloadBlob } from '@/utils/downloadBlob'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('报表运行 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('分别请求 CSV 与正式 XLSX Blob', async () => {
    const csv = new Blob(['\ufeff项目,金额'], { type: 'text/csv' })
    const xlsx = new Blob(['PK'], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    requestMock.mockResolvedValueOnce(csv).mockResolvedValueOnce(xlsx)
    await expect(exportReport('income-statement', '202603')).resolves.toBe(csv)
    await expect(renderReport('income-statement', '202603')).resolves.toBe(xlsx)
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/report/render/income-statement', method: 'GET', params: { period: '202603' }, responseType: 'blob' })
  })

  it('拒绝把业务错误 JSON 当作 CSV 下载', async () => {
    const blob = new Blob([JSON.stringify({ resultCode: -1, errorCode: '88888', errorInfo: '导出失败', data: null })], { type: 'application/json' })
    requestMock.mockResolvedValue(blob)
    await expect(exportReport('cash-flow', '202603')).rejects.toMatchObject({ message: '导出失败', errorCode: '88888' })
  })

  it('适配正式模板覆盖与导出日志分页', async () => {
    requestMock.mockResolvedValueOnce({ templateId: 'quant-cas-v1', totalLines: 2, mappedLines: 1, unmappedLines: 1, lines: [{ lineCode: 'IS-5', lineName: '营业收入', mapped: true, zeroFilled: false, value: -934.17 }, { lineCode: 'IS-6', lineName: '其他', mapped: false, value: null }] })
    const coverage = await getReportCoverage('income-statement', '202603')
    expect(coverage.lines[0]?.value).toBe('-934.17')
    expect(coverage.lines[1]?.mapped).toBe(false)

    requestMock.mockResolvedValueOnce({ page: 2, size: 5, total: 14, items: [{ id: 14, reportType: 'income-statement', format: 'xlsx', templateId: 'quant-cas-v1', status: 'SUCCESS' }] })
    const logs = await getReportExportLogs({ page: 2, size: 5 })
    expect(logs.items[0]?.id).toBe('14')
    expect(logs.total).toBe(14)
  })

  it('预算执行与差异使用独立分页接口', async () => {
    requestMock.mockResolvedValue({ total: 0, items: [] })
    await getBudgetExecution('202603', 2, 10)
    await getBudgetVariance('202603', 1, 20)
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/budget/query/page', method: 'GET', params: { period: '202603', page: 2, size: 10 } })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/budget/variance/page', method: 'GET', params: { period: '202603', page: 1, size: 20 } })
  })

  it('通过浏览器对象 URL 下载 Blob', async () => {
    vi.useFakeTimers()
    const create = vi.fn(() => 'blob:test-report')
    const revoke = vi.fn()
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: create, revokeObjectURL: revoke }))
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    downloadBlob(new Blob(['test']), 'report.csv')
    expect(click).toHaveBeenCalled()
    await vi.runAllTimersAsync()
    expect(revoke).toHaveBeenCalledWith('blob:test-report')
    click.mockRestore()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })
})
