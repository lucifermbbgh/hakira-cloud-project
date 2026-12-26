import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getDecisionOrders } from '@/api/decision360'
import type { QuantDecision } from '@/api/quant'
import { getTradeOrders } from '@/api/trade'
import type { TradeOrder } from '@/api/trade'

vi.mock('@/api/trade', () => ({ getTradeOrders: vi.fn(), getTradeOrderDetail: vi.fn() }))

function order(orderId: string, strategy: string): TradeOrder {
  return { orderId, accountId: 'SIM-1', code: '600000', name: '浦发银行', side: 'BUY', orderType: 'MARKET', price: null, qty: '100', filledQty: '0', filledAmount: '0', avgFillPrice: null, remainingQty: '100', status: 'NEW', tradeDate: '2026-12-21', tif: 'DAY', source: 'STRATEGY', strategy, portfolioId: 'PF-1', executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-18', createdBy: 'admin', rejectReason: '', createTime: '', updatedAt: '' }
}

const decision: QuantDecision = { decisionId: 'QD-1', decisionDate: '2026-12-18', ruleId: 'QR-1', ruleVersion: 1, runId: 'RUN-1', accountId: 'SIM-1', totalBudget: 100000, maxItems: 10, status: 'CONFIRMED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '' }

describe('Decision 360 order association', () => {
  beforeEach(() => vi.mocked(getTradeOrders).mockReset())

  it('reads every real page and matches only the exact decision id', async () => {
    vi.mocked(getTradeOrders)
      .mockResolvedValueOnce({ items: [order('ORD-1', 'QD-1'), ...Array.from({ length: 99 }, (_, index) => order(`OTHER-${index}`, 'QD-OTHER'))], total: 101, page: 1, size: 100 })
      .mockResolvedValueOnce({ items: [order('ORD-2', 'QD-1')], total: 101, page: 2, size: 100 })
    const result = await getDecisionOrders(decision)
    expect(result.map((item) => item.orderId)).toEqual(['ORD-1', 'ORD-2'])
    expect(getTradeOrders).toHaveBeenCalledTimes(2)
    expect(getTradeOrders).toHaveBeenCalledWith(expect.objectContaining({ accountId: 'SIM-1', fromDate: '2026-12-18', page: 2, size: 100 }))
  })

  it('fails instead of presenting an incomplete evidence chain', async () => {
    vi.mocked(getTradeOrders).mockResolvedValue({ items: [], total: 101, page: 1, size: 100 })
    await expect(getDecisionOrders(decision)).rejects.toThrow('委托分页数据不完整')
  })
})
