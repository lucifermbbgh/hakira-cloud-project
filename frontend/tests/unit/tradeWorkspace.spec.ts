import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getDailyPnl, getTradeAccount, getTradeFills, getTradeOrders, getTradeReconcileDetail } from '@/api/trade'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('交易工作台 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('适配账户总览和每日盈亏', async () => {
    requestMock.mockResolvedValueOnce({ accountId: 'SIM-001', cash: 100, marketValue: 20, totalEquity: 120, positionCount: 1 })
    await expect(getTradeAccount('SIM-001')).resolves.toMatchObject({ cash: '100', marketValue: '20', totalEquity: '120' })
    requestMock.mockResolvedValueOnce([{ tradeDate: '2026-01-06', realizedGross: 0, fees: 10.1, netPnl: -10.1 }])
    await expect(getDailyPnl()).resolves.toEqual([{ tradeDate: '2026-01-06', realizedGross: '0', fees: '10.1', netPnl: '-10.1' }])
  })

  it('成交和委托使用真实分页与筛选参数', async () => {
    requestMock.mockResolvedValueOnce({ page: 2, size: 10, total: 118, items: [{ fillId: 'F1', side: 'SELL', price: 4.121, qty: 1000 }] })
    const fills = await getTradeFills({ page: 2, size: 10, code: '510300', side: 'SELL', fromDate: '2026-01-01', toDate: '2026-12-31' })
    expect(fills.items[0]?.price).toBe('4.121')
    expect(fills.total).toBe(118)
    expect(requestMock).toHaveBeenCalledWith({ url: '/trade/fills', method: 'GET', params: { page: 2, size: 10, code: '510300', side: 'SELL', fromDate: '2026-01-01', toDate: '2026-12-31' } })

    requestMock.mockResolvedValueOnce({ page: 1, size: 20, total: 118, items: [{ orderId: 'O1', status: 'FILLED', filledQty: 1000 }] })
    await expect(getTradeOrders()).resolves.toMatchObject({ total: 118 })
  })

  it('适配标的对账明细和匹配状态', async () => {
    requestMock.mockResolvedValue({ allMatched: true, rows: [{ code: '510300', positionCost: 4157, ledgerCost: 4157, diff: 0, matched: true }] })
    const detail = await getTradeReconcileDetail('SIM-001')
    expect(detail.allMatched).toBe(true)
    expect(detail.rows[0]?.positionCost).toBe('4157')
  })
})
