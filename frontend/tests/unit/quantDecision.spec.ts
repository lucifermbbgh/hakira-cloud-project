import { beforeEach, describe, expect, it, vi } from 'vitest'

import { request } from '@/api/http'
import {
  cancelQuantDecision,
  confirmQuantDecision,
  createQuantDecision,
  getQuantDecision,
  getQuantDecisions,
  getQuantDecisionPage,
  getQuantDecisionStats,
  getQuantDecision360,
  previewQuantDecision,
  reviewQuantDecision,
} from '@/api/quant'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('量化决策与复盘 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('列表透传账户、日期、状态与限量参数', async () => {
    requestMock.mockResolvedValue([{ decisionId: 'QD-1', ruleVersion: 2, totalBudget: '100000', status: 'CONFIRMED' }])
    const decisions = await getQuantDecisions({ accountId: 'SIM-001', date: '2026-12-23', status: 'CONFIRMED', limit: 100 })
    expect(requestMock).toHaveBeenCalledWith({
      url: '/quant/decisions',
      method: 'GET',
      params: { accountId: 'SIM-001', date: '2026-12-23', status: 'CONFIRMED', limit: 100 },
    })
    expect(decisions[0]).toMatchObject({ decisionId: 'QD-1', ruleVersion: 2, totalBudget: 100000, status: 'CONFIRMED' })
    requestMock.mockResolvedValue([])
    await getQuantDecisions()
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/decisions', method: 'GET', params: { limit: 20 } })
  })

  it('买入分页使用真实 /page 并保留 totalPages', async () => {
    requestMock.mockResolvedValue({ items: [{ decisionId: 'QD-1', decisionType: 'BUY', ruleVersion: 1 }], total: 26, totalPages: 2, page: 1, size: 20 })
    const result = await getQuantDecisionPage({ accountId: 'SIM-QTEST-01', source: 'RULE', page: 1, size: 20 })
    expect(result).toMatchObject({ total: 26, totalPages: 2, page: 1, size: 20 })
    expect(result.items[0]).toMatchObject({ decisionId: 'QD-1', ruleVersion: 1 })
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/decisions/page', method: 'GET', params: { accountId: 'SIM-QTEST-01', source: 'RULE', page: 1, size: 20 } })
  })

  it('详情适配买前项与嵌套逐股复盘', async () => {
    requestMock.mockResolvedValue({
      decision: { decisionId: 'QD-1', ruleId: 'QR-MED-SCORE-V1', ruleVersion: 1, exitPolicy: { stopLossPct: 0.03 } },
      reviewPrecheck: { state: 'NOT_READY', canReview: false, canCancel: false, primaryBlocker: 'NOT_CLOSED', blockers: [{ code: 'NOT_CLOSED', message: '尚有持仓未卖出/数量不闭合' }], warnings: [], counts: { openQty: 100 }, executionWindow: { passed: true } },
      items: [{ rankNo: 1, code: '000423', name: '东阿阿胶', score: '78.74', triggered: true, targetWeight: 0.1, plannedQty: 200, referencePrice: 49.9, estimatedAmount: 9980 }],
      review: {
        reviewId: 'QR-1', reviewDate: '2026-12-23', buyAmount: 53123, sellAmount: 53285, fees: 87.7,
        grossPnl: 162, netPnl: 74.3, netReturn: 0.001398, benchmarkReturn: -0.008557,
        excessReturn: 0.009955, mae: -0.01, mfe: 0.02, openGapPct: 0.002, win: true,
        exitReason: 'TIME_EXIT', followUp: 'NO_ACTION', followUpNote: '样例',
        detail: {
          orderCount: 12, fillCount: 12,
          items: [{ code: '000423', name: '东阿阿胶', buyQty: 200, sellQty: 200, buyAvgPrice: 49.9, sellAvgPrice: 50.1, buyAmount: 9980, sellAmount: 10020, buyFees: 10, sellFees: 10, netPnl: 20, netReturn: 0.002, mae: -0.01, mfe: 0.02, openGapPct: 0.002 }],
        },
      },
    })
    const detail = await getQuantDecision('QD/1')
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/decisions/QD%2F1', method: 'GET' })
    expect(detail.decision.exitPolicy).toEqual({ stopLossPct: 0.03 })
    expect(detail.reviewPrecheck).toMatchObject({ state: 'NOT_READY', canReview: false, primaryBlocker: 'NOT_CLOSED' })
    expect(detail.reviewPrecheck?.blockers[0]?.message).toBe('尚有持仓未卖出/数量不闭合')
    expect(detail.items[0]).toMatchObject({ code: '000423', score: 78.74, plannedQty: 200, estimatedAmount: 9980 })
    expect(detail.review).toMatchObject({ netPnl: 74.3, orderCount: 12, fillCount: 12, win: true })
    expect(detail.review?.items[0]).toMatchObject({ code: '000423', buyQty: 200, sellQty: 200, netPnl: 20 })
  })

  it('详情无复盘时保留 null，预览适配汇总和逐项信号', async () => {
    requestMock.mockResolvedValueOnce({ decision: { decisionId: 'QD-1' }, items: [], review: null }).mockResolvedValueOnce({
      decisionId: 'QD-1', tradeDate: '2026-12-23', exitPolicy: {}, feeModel: '假设费后',
      summary: { openGapPct: 0.001, avgHypoNetReturnOpen: -0.001, avgHypoNetReturnClose: 0.002, openStopCount: 0, intradayStopCount: 1, takeProfitCount: 3, allBarsAvailable: true },
      items: [{ code: '000423', name: '东阿阿胶', plannedQty: 200, referencePrice: 49.9, available: true, openGapPct: 0.001, hypoNetReturnOpen: -0.001, hypoNetReturnClose: 0.002, openStopTriggered: false, intradayStopTouched: true, takeProfitTouched: false }],
    })
    expect((await getQuantDecision('QD-1')).review).toBeNull()
    const preview = await previewQuantDecision('QD-1', '2026-12-23')
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/decisions/QD-1/preview', method: 'GET', params: { tradeDate: '2026-12-23' } })
    expect(preview.summary).toMatchObject({ intradayStopCount: 1, takeProfitCount: 3, allBarsAvailable: true })
    expect(preview.items[0]).toMatchObject({ available: true, intradayStopTouched: true, hypoNetReturnClose: 0.002 })
  })

  it('累计统计与决策写接口使用约定路径和请求体', async () => {
    requestMock.mockResolvedValueOnce({ decisions: 2, reviewed: 1, winRate: 1, cumulativeNetPnl: 74.3, cumulativeFees: 87.7, avgNetReturn: 0.001398, avgExcessReturn: 0.009955, profitFactor: null, maxDrawdownPct: 0 })
    const stats = await getQuantDecisionStats({ accountId: 'SIM-001', from: '2026-12-01', to: '2026-12-23' })
    expect(stats).toEqual({ decisions: 2, reviewed: 1, winRate: 1, cumulativeNetPnl: 74.3, cumulativeFees: 87.7, avgNetReturn: 0.001398, avgExcessReturn: 0.009955, profitFactor: undefined, maxDrawdownPct: 0 })
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/decisions/stats', method: 'GET', params: { accountId: 'SIM-001', from: '2026-12-01', to: '2026-12-23' } })

    requestMock.mockResolvedValue({ decision: { decisionId: 'QD-NEW' }, items: [], review: null })
    const createPayload = { runId: 'QRUN-1', accountId: 'SIM-001', totalBudget: 100000, maxItems: 10, exitPolicy: { stopLossPct: 0.03 }, note: '单测' }
    const reviewPayload = { reviewDate: '2026-12-23', exitReason: 'TIME_EXIT', followUp: 'NO_ACTION', followUpNote: '单测' }
    await createQuantDecision(createPayload)
    await confirmQuantDecision('QD/1')
    await cancelQuantDecision('QD/1')
    await reviewQuantDecision('QD/1', reviewPayload)
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/decisions', method: 'POST', data: createPayload })
    expect(requestMock).toHaveBeenNthCalledWith(3, { url: '/quant/decisions/QD%2F1/confirm', method: 'POST' })
    expect(requestMock).toHaveBeenNthCalledWith(4, { url: '/quant/decisions/QD%2F1/cancel', method: 'POST' })
    expect(requestMock).toHaveBeenNthCalledWith(5, { url: '/quant/decisions/QD%2F1/review', method: 'POST', data: reviewPayload })
  })

  it('Decision 360 聚合使用编码后的决策 ID 并保留证据结构', async () => {
    requestMock.mockResolvedValue({ generatedAt: '2026-12-28T16:40:00+08:00', decisionId: 'QD/1', legacy: true, formalEligible: false, precheck: { state: 'LEGACY_READ_ONLY', blockers: [], warnings: [], counts: {} }, decisionDoc: { completeness: { frozen: false, memoFrozen: false }, snapshot: null }, execution: { linked: false, orders: [], fills: [], vouchers: [], voucherGaps: [], auditLog: [] }, timeline: [], missing: [], legacyCompat: { notice: '历史线索', strategyMatchedOrderCount: 13 } })
    const result = await getQuantDecision360('QD/1')
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/decisions/QD%2F1/360', method: 'GET' })
    expect(result).toMatchObject({ decisionId: 'QD/1', legacy: true, formalEligible: false, legacyCompat: { strategyMatchedOrderCount: 13 } })
    expect(result.execution.linked).toBe(false)
    expect(result.precheck.state).toBe('LEGACY_READ_ONLY')
  })
})
