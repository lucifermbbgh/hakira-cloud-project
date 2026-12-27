import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getDecisionEvidence, getDecisionOrders } from '@/api/decision360'
import { request } from '@/api/http'
import { getQuantDecision, getQuantRule, getQuantRun, toQuantDecision } from '@/api/quant'
import type { QuantDecision, QuantDecisionDetail, QuantRule, QuantRunDetail } from '@/api/quant'
import { getTradeOrderDetail, getTradeOrders, toTradeOrder } from '@/api/trade'
import type { TradeOrder } from '@/api/trade'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
vi.mock('@/api/quant', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/quant')>(),
  getQuantDecision: vi.fn(),
  getQuantRule: vi.fn(),
  getQuantRun: vi.fn(),
}))
vi.mock('@/api/trade', async (importOriginal) => ({
  ...await importOriginal<typeof import('@/api/trade')>(),
  getTradeOrders: vi.fn(),
  getTradeOrderDetail: vi.fn(),
}))

function order(orderId: string, decisionId = 'QD-1', strategy = 'FREE-TEXT'): TradeOrder {
  return { orderId, accountId: 'SIM-1', code: '600000', name: '浦发银行', side: 'BUY', orderType: 'MARKET', price: null, qty: '100', filledQty: '0', filledAmount: '0', avgFillPrice: null, remainingQty: '100', status: 'NEW', tradeDate: '2026-12-21', tif: 'DAY', source: 'STRATEGY', strategy, decisionId, portfolioId: 'PF-1', executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-18', createdBy: 'admin', rejectReason: '', createTime: '', updatedAt: '' }
}

const decision: QuantDecision = { decisionId: 'QD-1', decisionDate: '2026-12-18', source: 'RULE', ruleId: 'QR-1', ruleVersion: 1, runId: 'RUN-1', accountId: 'SIM-1', totalBudget: 100000, maxItems: 10, status: 'CONFIRMED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '' }

function detail(current: QuantDecision, legacy = false): QuantDecisionDetail {
  return { decision: current, items: [], review: null, legacy }
}

const rule = { ruleId: 'QR-1', ruleName: '真实规则', ruleType: 'SCORE', logicOp: 'AND', industryCode: '', description: '', status: 'ACTIVE', version: 1, createdBy: '', createdAt: '', updatedAt: '', items: [] } as QuantRule
const run = { run: { runId: 'RUN-1', ruleId: 'QR-1', ruleVersion: 1, tradeDate: '2026-12-18', industryCode: '', status: 'DONE', universeSize: 1, hitCount: 1, createdAt: '' }, results: [] } as QuantRunDetail

describe('Decision 360 explicit order association', () => {
  beforeEach(() => { vi.resetAllMocks() })

  it('uses decisionId server filtering on every page without strategy matching', async () => {
    vi.mocked(getTradeOrders)
      .mockResolvedValueOnce({ items: [order('ORD-1'), ...Array.from({ length: 99 }, (_, index) => order(`LINKED-${index}`))], total: 101, page: 1, size: 100 })
      .mockResolvedValueOnce({ items: [order('ORD-2')], total: 101, page: 2, size: 100 })
    const result = await getDecisionOrders(decision)
    expect(result).toHaveLength(101)
    expect(result[0]?.orderId).toBe('ORD-1')
    expect(result.at(-1)?.orderId).toBe('ORD-2')
    expect(getTradeOrders).toHaveBeenCalledTimes(2)
    expect(getTradeOrders).toHaveBeenNthCalledWith(1, { decisionId: 'QD-1', accountId: 'SIM-1', page: 1, size: 100 })
    expect(getTradeOrders).toHaveBeenNthCalledWith(2, { decisionId: 'QD-1', accountId: 'SIM-1', page: 2, size: 100 })
  })

  it('fails instead of presenting an incomplete explicit evidence chain', async () => {
    vi.mocked(getTradeOrders).mockResolvedValue({ items: [], total: 101, page: 1, size: 100 })
    await expect(getDecisionOrders(decision)).rejects.toThrow('委托分页数据不完整')
  })

  it('maps nullable decisionId from trade responses', () => {
    expect(toTradeOrder({ orderId: 'ORD-1', decisionId: 'QD-1' }).decisionId).toBe('QD-1')
    expect(toTradeOrder({ orderId: 'ORD-2', decision_id: 'QD-2' }).decisionId).toBe('QD-2')
    expect(toTradeOrder({ orderId: 'ORD-OLD', decisionId: null }).decisionId).toBeNull()
  })
})

describe('Decision 360 source and legacy compatibility', () => {
  beforeEach(() => { vi.resetAllMocks() })

  it('preserves MANUAL null fields instead of converting them to empty strings or zero', () => {
    const manual = toQuantDecision({
      decisionId: 'QD-MANUAL', decisionDate: '2026-12-27', source: 'MANUAL', accountId: 'SIM-1',
      ruleId: null, ruleVersion: null, runId: null, maxItems: null, totalBudget: 10000,
    })
    expect(manual.source).toBe('MANUAL')
    expect(manual.ruleId).toBeNull()
    expect(manual.ruleVersion).toBeNull()
    expect(manual.runId).toBeNull()
    expect(manual.maxItems).toBeNull()
  })

  it('does not request rule or run for MANUAL null fields and still reads explicit execution', async () => {
    const manual = toQuantDecision({
      decisionId: 'QD-MANUAL', decisionDate: '2026-12-27', source: 'MANUAL', accountId: 'SIM-1',
      ruleId: null, ruleVersion: null, runId: null, maxItems: null, totalBudget: 10000,
    })
    const linked = order('ORD-MANUAL', 'QD-MANUAL')
    vi.mocked(getQuantDecision).mockResolvedValue(detail(manual))
    vi.mocked(getTradeOrders).mockResolvedValue({ items: [linked], total: 1, page: 1, size: 100 })
    vi.mocked(getTradeOrderDetail).mockResolvedValue({ ...linked, fills: [] })

    const result = await getDecisionEvidence('QD-MANUAL')

    expect(getQuantRule).not.toHaveBeenCalled()
    expect(getQuantRun).not.toHaveBeenCalled()
    expect(request).not.toHaveBeenCalled()
    expect(getTradeOrders).toHaveBeenCalledWith({ decisionId: 'QD-MANUAL', accountId: 'SIM-1', page: 1, size: 100 })
    expect(result.rule).toBeNull()
    expect(result.run).toBeNull()
    expect(result.orders.map((item) => item.orderId)).toEqual(['ORD-MANUAL'])
    expect(result.legacyCompat).toBeNull()
  })

  it('keeps legacy strategy matches as hints only, never as formal orders or fills', async () => {
    vi.mocked(getQuantDecision).mockResolvedValue(detail(decision, true))
    vi.mocked(getQuantRule).mockResolvedValue(rule)
    vi.mocked(getQuantRun).mockResolvedValue(run)
    vi.mocked(getTradeOrders).mockResolvedValue({ items: [], total: 0, page: 1, size: 100 })
    vi.mocked(request).mockResolvedValue({
      legacyCompat: {
        strategyMatchedOrderIds: ['ORD-OLD-1', 'ORD-OLD-2'],
        notice: '旧 strategy 命中不是决策关联依据，也不计入执行证据/复盘。',
      },
    })

    const result = await getDecisionEvidence('QD-1')

    expect(request).toHaveBeenCalledWith({ url: '/quant/decisions/QD-1/360', method: 'GET' })
    expect(result.orders).toEqual([])
    expect(result.legacyCompat?.strategyMatchedOrderIds).toEqual(['ORD-OLD-1', 'ORD-OLD-2'])
    expect(result.legacyCompat?.notice).toContain('不是决策关联依据')
    expect(getTradeOrderDetail).not.toHaveBeenCalled()
  })
})
