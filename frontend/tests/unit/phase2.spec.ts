import { beforeEach, describe, expect, it, vi } from 'vitest'

import { cancelTradeOrder, createTradeAccount, createTradeOrder, executeTradeOrders, getTradeOrders, getTradePositions, unlockTradePositions, updateTradeOrder } from '@/api/trade'
import { getDailyBars, getMarketInstruments } from '@/api/market'
import { getPortfolio, getRiskAlerts } from '@/api/portfolio'
import { getChainBlocks, verifyChain } from '@/api/chain'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('二期交易执行与只读工作台', () => {
  beforeEach(() => requestMock.mockReset())
  it('账户级持仓与订单筛选包含扩展字段', async () => {
    requestMock.mockResolvedValueOnce([{ accountId: 'SIM-ACCT-02', code: '510300', quantity: 19400, qtyAvailable: 0 }])
    await expect(getTradePositions('SIM-ACCT-02')).resolves.toMatchObject([{ accountId: 'SIM-ACCT-02', qtyAvailable: '0' }])
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/trade/positions', method: 'GET', params: { accountId: 'SIM-ACCT-02' } })
    requestMock.mockResolvedValueOnce({ page: 1, size: 20, total: 1, items: [{ orderId: 'O1', status: 'PARTIALLY_FILLED', qty: 1000, filledQty: 400, remainingQty: 600, avgFillPrice: 4.1, filledAmount: 1640 }] })
    const orders = await getTradeOrders({ accountId: 'SIM-001', status: 'PARTIALLY_FILLED', code: '510300', side: 'BUY', page: 1, size: 20 })
    expect(orders.items[0]).toMatchObject({ remainingQty: '600', avgFillPrice: '4.1', filledAmount: '1640' })
  })
  it('订单、撮合、解锁与开户使用正确方法和参数', async () => {
    requestMock.mockResolvedValue({})
    const order = { accountId: 'SIM-001', code: '510300', side: 'BUY' as const, qty: 100, orderType: 'LIMIT' as const, price: 4, tif: 'GTC' as const, tradeDate: '2026-12-22' }
    await createTradeOrder(order); await updateTradeOrder('O/1', { qty: 200 }); await cancelTradeOrder('O/1')
    await executeTradeOrders({ tradeDate: '2026-12-22', accountId: 'SIM-001', participationRate: 0.1 })
    await unlockTradePositions({ tradeDate: '2026-12-22', accountId: 'SIM-001' })
    await createTradeAccount({ accountId: 'SIM-ACCT-03', name: '测试', initialCash: '200000.00' })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/trade/orders/O%2F1', method: 'PATCH', data: { qty: 200 } })
    expect(requestMock).toHaveBeenNthCalledWith(4, { url: '/trade/orders/execute', method: 'POST', params: { tradeDate: '2026-12-22', accountId: 'SIM-001', participationRate: 0.1 } })
    expect(requestMock).toHaveBeenNthCalledWith(6, { url: '/trade/accounts', method: 'POST', data: { accountId: 'SIM-ACCT-03', name: '测试', initialCash: '200000.00' } })
  })
  it('行情、组合和链查询只使用真实契约', async () => {
    requestMock.mockResolvedValueOnce({ page: 1, size: 2, total: 1, items: [{ code: '510300' }] }).mockResolvedValueOnce({ code: '510300', items: [] }).mockResolvedValueOnce({ portfolioId: 'PF-001' }).mockResolvedValueOnce([]).mockResolvedValueOnce({ valid: true, chainValid: true, issues: [] }).mockResolvedValueOnce({ page: 1, size: 20, total: 15, items: [] })
    await getMarketInstruments({ keyword: '510300', page: 1, size: 2 })
    await getDailyBars({ code: '510300', start: '2026-01-01', end: '2026-12-22', adjust: 'qfq' })
    await getPortfolio('PF-001'); await getRiskAlerts({ portfolioId: 'PF-001', limit: 200 }); await verifyChain(); await getChainBlocks()
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/market/bars/daily', method: 'GET', params: { code: '510300', start: '2026-01-01', end: '2026-12-22', adjust: 'qfq' } })
    expect(requestMock).toHaveBeenNthCalledWith(6, { url: '/chain/blocks', method: 'GET', params: { page: 1, size: 20 } })
  })
})
