import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getFeedbackFactorEvidence, getFeedbackGatePreview, getFeedbackReviews, getFeedbackSummary } from '@/api/feedback'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('交易反馈 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('反馈指标和来源使用 20D 只读契约并保留 NO_FEEDBACK_DATA null', async () => {
    const params = { accountId: 'SIM-QTEST-01', scopeType: 'STOCK' as const, scopeId: '600285', asOf: '2026-11-01', window: 20 as const }
    requestMock.mockResolvedValueOnce({ status: 'NO_FEEDBACK_DATA', sampleCount: 0, metrics: { winRate: null, netPnl: null, stopLossCount: null } }).mockResolvedValueOnce({ sampleCount: 0, items: [] })
    const summary = await getFeedbackSummary(params)
    const reviews = await getFeedbackReviews(params)
    expect(summary.metrics.winRate).toBeNull()
    expect(summary.metrics.stopLossCount).toBeNull()
    expect(reviews.items).toEqual([])
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/quant/feedback/summary', method: 'GET', params })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/feedback/reviews', method: 'GET', params })
  })

  it('Shadow 预览保留 shadowOnly、productionPolicy=false 与 retrospectiveOnly', async () => {
    const params = { accountId: 'SIM-QTEST-01', ruleId: 'QR-BANK-SCORE-V1', date: '2026-12-25', window: 20 as const, lossStreakThreshold: 2, outcomeAsOf: '2026-12-29' }
    requestMock.mockResolvedValue({ shadowOnly: true, productionPolicy: false, candidates: [{ code: '002142', gateDecision: 'WOULD_BLOCK', subsequentOutcome: { retrospectiveOnly: true } }] })
    const result = await getFeedbackGatePreview(params)
    expect(result.shadowOnly).toBe(true)
    expect(result.productionPolicy).toBe(false)
    expect(result.candidates[0]?.subsequentOutcome?.retrospectiveOnly).toBe(true)
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/feedback/gate-preview', method: 'GET', params })
  })

  it('反馈因子证据使用响应中的 validationId/panelId，不推算或伪造 ID', async () => {
    requestMock.mockImplementation(async (config = {}) => {
      const { url, method } = config
      if (!url) return
      expect(method).toBe('GET')
      if (url === '/quant/research/factor-validations') return { items: [{ validationId: 'VL-A', panelId: 'FP-REAL' }] }
      if (url === '/quant/research/factor-validations/VL-A') return { validationId: 'VL-A', sampleStatus: 'INSUFFICIENT', horizonSummaries: [{ horizonDays: 20, reasons: { NO_FORWARD_WINDOW: 17 } }] }
      if (url === '/quant/research/factor-panels/FP-REAL') return { panelId: 'FP-REAL', coverageRatio: 0.0048, okCount: 425, rowCount: 88638 }
      throw new Error(`unexpected ${url}`)
    })
    const evidence = await getFeedbackFactorEvidence()
    expect(evidence).toHaveLength(3)
    expect(evidence[0]?.panel.panelId).toBe('FP-REAL')
    expect(evidence[0]?.panel.coverageRatio).toBe(0.0048)
    expect(evidence[0]?.validation.sampleStatus).toBe('INSUFFICIENT')
    const calls = requestMock.mock.calls.map(([config]) => config).filter(Boolean)
    expect(calls).toHaveLength(9)
    expect(calls.every((config) => config.method === 'GET')).toBe(true)
  })
})
