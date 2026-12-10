import { request } from '@/api/http'
import { ApiError, isResult } from '@/api/result'
import { expectRecordArray, readField, readString } from '@/api/runtime'
import type { components } from '@/api/types/entry'

export type LedgerAccountItem = components['schemas']['LedgerAccountItem']
export type LedgerEntryItem = components['schemas']['LedgerEntryItem']
export type BalanceSheet = components['schemas']['BalanceSheetResponse']
export type BalanceSheetItem = components['schemas']['Item']
export type IncomeStatement = components['schemas']['IncomeStatementResponse']
export type CashFlowStatement = components['schemas']['CashFlowResponse']

export function getGeneralLedger(period: string): Promise<LedgerAccountItem[]> {
  return request<LedgerAccountItem[]>({ url: '/report/ledger', method: 'GET', params: { period } })
}

export function getDetailLedger(subjectCode: string, period: string): Promise<LedgerEntryItem[]> {
  return request<LedgerEntryItem[]>({
    url: '/report/detail-ledger',
    method: 'GET',
    params: { subjectCode, period },
  })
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

export interface ReportTemplateLine {
  id?: number
  reportCode: string
  lineCode: string
  lineName: string
  subjectCodes: string
  sort: number
  status: number
}

export async function getReportTemplates(reportCode = 'INCOME_STATEMENT'): Promise<ReportTemplateLine[]> {
  const data = await request<unknown>({ url: '/report/templates', method: 'GET', params: { reportCode } })
  return expectRecordArray(data, '报表模板').map((record) => {
    const sort = Number(readField(record, 'sort'))
    const status = Number(readField(record, 'status'))
    const id = Number(readField(record, 'id'))
    return {
      id: Number.isFinite(id) ? id : undefined,
      reportCode: readString(record, 'reportCode', 'report_code') || reportCode,
      lineCode: readString(record, 'lineCode', 'line_code'),
      lineName: readString(record, 'lineName', 'line_name'),
      subjectCodes: readString(record, 'subjectCodes', 'subject_codes'),
      sort: Number.isFinite(sort) ? sort : 0,
      status: Number.isFinite(status) ? status : 0,
    }
  })
}

export function saveReportTemplates(reportCode: string, lines: ReportTemplateLine[]): Promise<number> {
  return request<number>({ url: `/report/templates/${encodeURIComponent(reportCode)}`, method: 'PUT', data: lines })
}

export async function exportReport(reportType: ReportType, period: string): Promise<Blob> {
  const data = await request<Blob>({
    url: `/report/export/${reportType}`,
    method: 'GET',
    params: { period },
    responseType: 'blob',
  })
  if (!(data instanceof Blob)) throw new ApiError('报表导出响应格式不正确')
  if (data.type.toLowerCase().includes('json')) {
    let body: unknown
    try {
      body = JSON.parse(await data.text())
    } catch {
      throw new ApiError('报表导出响应格式不正确')
    }
    if (isResult(body)) {
      throw new ApiError(body.errorInfo || '报表导出失败', {
        resultCode: body.resultCode,
        errorCode: body.errorCode || undefined,
      })
    }
    throw new ApiError('报表导出响应格式不正确')
  }
  return data
}
