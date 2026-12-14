import { request } from '@/api/http'
import { ApiError, isResult } from '@/api/result'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readAmount, readField, readString } from '@/api/runtime'
import type { components } from '@/api/types/entry'

export type LedgerAccountItem = components['schemas']['LedgerAccountItem']
export type LedgerEntryItem = components['schemas']['LedgerEntryItem']
export type BalanceSheet = components['schemas']['BalanceSheetResponse']
export type BalanceSheetItem = components['schemas']['Item']
export type IncomeStatement = components['schemas']['IncomeStatementResponse']
export type CashFlowStatement = components['schemas']['CashFlowResponse']
export type BudgetPage = components['schemas']['BudgetPageResponse']
export type BudgetItem = components['schemas']['BudgetItem']

export function getGeneralLedger(period: string): Promise<LedgerAccountItem[]> {
  return request<LedgerAccountItem[]>({ url: '/report/ledger', method: 'GET', params: { period } })
}

export function getDetailLedger(subjectCode: string, period: string): Promise<LedgerEntryItem[]> {
  return request<LedgerEntryItem[]>({ url: '/report/detail-ledger', method: 'GET', params: { subjectCode, period } })
}

export function getJournal(period: string): Promise<LedgerEntryItem[]> {
  return request<LedgerEntryItem[]>({ url: '/report/journal', method: 'GET', params: { period } })
}

export function getBalanceSheet(period: string): Promise<BalanceSheet> {
  return request<BalanceSheet>({ url: '/report/balance-sheet', method: 'GET', params: { period } })
}

export function getIncomeStatement(period: string): Promise<IncomeStatement> {
  return request<IncomeStatement>({ url: '/report/income-statement', method: 'GET', params: { period } })
}

export function getCashFlowStatement(period: string): Promise<CashFlowStatement> {
  return request<CashFlowStatement>({ url: '/report/cash-flow', method: 'GET', params: { period } })
}

export type ReportType = 'balance-sheet' | 'income-statement' | 'cash-flow'

export interface ReportCoverageLine {
  lineCode: string
  lineName: string
  mapped: boolean
  zeroFilled: boolean
  value: string | null
}

export interface ReportCoverage {
  templateId: string
  reportType: string
  period: string
  sheet: string
  totalLines: number
  mappedLines: number
  zeroFilledLines: number
  renderedLines: number
  unmappedLines: number
  lines: ReportCoverageLine[]
}

export interface ReportExportLog {
  id: string
  reportType: string
  period: string
  format: string
  templateId: string
  operator: string
  status: string
  ip: string
  createdAt: string
}

function numberField(record: ReturnType<typeof expectRecord>, key: string): number {
  return Number(readField(record, key) ?? 0)
}

async function requestReportBinary(url: string, period: string): Promise<Blob> {
  const data = await request<Blob>({ url, method: 'GET', params: { period }, responseType: 'blob' })
  if (!(data instanceof Blob)) throw new ApiError('报表导出响应格式不正确')
  if (data.type.toLowerCase().includes('json')) {
    let body: unknown
    try {
      body = JSON.parse(await data.text())
    } catch {
      throw new ApiError('报表导出响应格式不正确')
    }
    if (isResult(body)) {
      throw new ApiError(body.errorInfo || '报表导出失败', { resultCode: body.resultCode, errorCode: body.errorCode || undefined })
    }
    throw new ApiError('报表导出响应格式不正确')
  }
  return data
}

export function exportReport(reportType: ReportType, period: string): Promise<Blob> {
  return requestReportBinary(`/report/export/${reportType}`, period)
}

export function renderReport(reportType: ReportType, period: string): Promise<Blob> {
  return requestReportBinary(`/report/render/${reportType}`, period)
}

export async function getReportCoverage(reportType: ReportType, period: string): Promise<ReportCoverage> {
  const record = expectRecord(await request<unknown>({
    url: '/report/render/coverage', method: 'GET', params: { reportType, period },
  }), '模板覆盖统计')
  return {
    templateId: readString(record, 'templateId'),
    reportType: readString(record, 'reportType'),
    period: readString(record, 'period'),
    sheet: readString(record, 'sheet'),
    totalLines: numberField(record, 'totalLines'),
    mappedLines: numberField(record, 'mappedLines'),
    zeroFilledLines: numberField(record, 'zeroFilledLines'),
    renderedLines: numberField(record, 'renderedLines'),
    unmappedLines: numberField(record, 'unmappedLines'),
    lines: expectRecordArray(readField(record, 'lines') ?? [], '模板覆盖明细').map((line) => ({
      lineCode: readString(line, 'lineCode'),
      lineName: readString(line, 'lineName'),
      mapped: readField(line, 'mapped') === true,
      zeroFilled: readField(line, 'zeroFilled') === true,
      value: readAmount(line, 'value'),
    })),
  }
}

export async function getReportExportLogs(params: { page?: number; size?: number } = {}): Promise<PageResult<ReportExportLog>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const record = expectRecord(await request<unknown>({
    url: '/report/export/logs', method: 'GET', params: { page, size },
  }), '报表导出日志')
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], '报表导出日志').map((item) => ({
      id: readString(item, 'id'),
      reportType: readString(item, 'reportType'),
      period: readString(item, 'period'),
      format: readString(item, 'format'),
      templateId: readString(item, 'templateId'),
      operator: readString(item, 'operator'),
      status: readString(item, 'status'),
      ip: readString(item, 'ip'),
      createdAt: readString(item, 'createdAt'),
    })),
    total: numberField(record, 'total'),
    page: numberField(record, 'page') || page,
    size: numberField(record, 'size') || size,
  }
}

export async function getBudgetExecution(period: string, page = 1, size = 20): Promise<BudgetPage> {
  const data = await request<BudgetPage>({ url: '/budget/query/page', method: 'GET', params: { period, page, size } })
  return { ...data, items: data.items ?? [], page: data.page ?? page, size: data.size ?? size, total: data.total ?? 0 }
}

export async function getBudgetVariance(period: string, page = 1, size = 20): Promise<BudgetPage> {
  const data = await request<BudgetPage>({ url: '/budget/variance/page', method: 'GET', params: { period, page, size } })
  return { ...data, items: data.items ?? [], page: data.page ?? page, size: data.size ?? size, total: data.total ?? 0 }
}
