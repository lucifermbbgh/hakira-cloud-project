import { request } from '@/api/http'
import type { components } from '@/api/types/trade'

export type PortfolioSummary = components['schemas']['PortfolioSummary']
export type PortfolioDetail = components['schemas']['PortfolioDetail']
export type RebalanceAdvice = components['schemas']['RebalanceResponse']
export type RiskEvaluation = components['schemas']['RiskEvaluation']
export type RiskAlert = components['schemas']['RiskAlertView']

export function getPortfolios(): Promise<PortfolioSummary[]> {
  return request<PortfolioSummary[]>({ url: '/trade/portfolio', method: 'GET' })
}

export function getPortfolio(id: string): Promise<PortfolioDetail> {
  return request<PortfolioDetail>({ url: `/trade/portfolio/${encodeURIComponent(id)}`, method: 'GET' })
}

export function getRebalanceAdvice(id: string): Promise<RebalanceAdvice> {
  return request<RebalanceAdvice>({ url: `/trade/portfolio/${encodeURIComponent(id)}/rebalance`, method: 'GET' })
}

export function getPortfolioRisk(id: string): Promise<RiskEvaluation> {
  return request<RiskEvaluation>({ url: `/trade/portfolio/${encodeURIComponent(id)}/risk`, method: 'GET' })
}

export function getRiskAlerts(params: { portfolioId?: string; status?: string; ruleType?: string; limit?: number } = {}): Promise<RiskAlert[]> {
  return request<RiskAlert[]>({ url: '/trade/risk/alerts', method: 'GET', params: { ...params, limit: params.limit ?? 50 } })
}

export function acknowledgeRiskAlert(alertId: string): Promise<unknown> {
  return request({ url: `/trade/risk/alerts/${encodeURIComponent(alertId)}/ack`, method: 'POST' })
}
