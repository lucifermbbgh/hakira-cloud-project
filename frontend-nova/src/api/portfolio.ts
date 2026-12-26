import { request } from '@/api/http'
import { expectRecordArray, readNumber, readOptionalNumber, readString } from '@/api/runtime'

export interface PortfolioSummary {
  portfolioId: string
  name: string
  accountId: string
  accountName: string
  status: string
  description: string
  itemCount: number
}

export interface RiskAlert {
  alertId: string
  portfolioId: string
  accountId: string
  code: string
  codeName: string
  ruleType: string
  severity: string
  status: string
  message: string
  metricValue?: number
  limitValue?: number
  tradeDate: string
  createdAt: string
  ackedAt: string
  ackedBy: string
}

export async function getPortfolios(): Promise<PortfolioSummary[]> {
  const data = await request<unknown>({ url: '/trade/portfolio', method: 'GET' })
  return expectRecordArray(data, '组合列表').map((record) => ({
    portfolioId: readString(record, 'portfolioId'), name: readString(record, 'name'),
    accountId: readString(record, 'accountId'), accountName: readString(record, 'accountName'),
    status: readString(record, 'status'), description: readString(record, 'description'),
    itemCount: readNumber(record, 'itemCount'),
  }))
}

export async function getRiskAlerts(params: { portfolioId?: string; status?: string; ruleType?: string; limit?: number } = {}): Promise<RiskAlert[]> {
  const data = await request<unknown>({ url: '/trade/risk/alerts', method: 'GET', params: { ...params, limit: params.limit ?? 50 } })
  return expectRecordArray(data, '风控告警').map((record) => ({
    alertId: readString(record, 'alertId'), portfolioId: readString(record, 'portfolioId'),
    accountId: readString(record, 'accountId'), code: readString(record, 'code'), codeName: readString(record, 'codeName'),
    ruleType: readString(record, 'ruleType'), severity: readString(record, 'severity'), status: readString(record, 'status'),
    message: readString(record, 'message'), metricValue: readOptionalNumber(record, 'metricValue'),
    limitValue: readOptionalNumber(record, 'limitValue'), tradeDate: readString(record, 'tradeDate'),
    createdAt: readString(record, 'createdAt'), ackedAt: readString(record, 'ackedAt'), ackedBy: readString(record, 'ackedBy'),
  }))
}
