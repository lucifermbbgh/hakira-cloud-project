import { beforeEach, describe, expect, it, vi } from 'vitest'

import { confirmExitDecision, createExitDecision, getExitDecision, getExitDecisionPage, getExitDecisions } from '@/api/quant'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('SELL/EXIT 决策 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('列表透传筛选并适配独立决策、父决策与执行证据', async () => {
    requestMock.mockResolvedValueOnce([{ exitDecisionId: 'EXD-1', parentDecisionId: 'QD-1', decisionType: 'SELL', parentRuleVersion: 1 }]).mockResolvedValueOnce({
      decision: { exitDecisionId: 'EXD-1', parentDecisionId: 'QD-1', decisionType: 'SELL', parentRuleVersion: 1 },
      items: [{ code: '000538', name: '云南白药', heldQty: 100, availableQty: 100, avgCost: 53.8905, observedPrice: 54.35, netReturn: 0.007084, action: 'SELL', exitReason: 'TAKE_PROFIT_NET', detail: { nextCheck: 'INTRADAY_STOP_TAKE_OR_TIME_EXIT', explain: '开盘实际成本净收益 0.71% 命中止盈阈值' } }],
      parentDecision: { decisionId: 'QD-1', decisionDate: '2026-11-30', status: 'CONFIRMED' },
      execution: { linked: true, orders: [{ orderId: 'ORD-1', decisionId: 'QD-1' }], fills: [{ fillId: 'FILL-1', orderId: 'ORD-1', price: 54.35 }],
    } })
    expect((await getExitDecisions({ accountId: 'SIM-QTEST-01', date: '2026-12-02', status: 'CONFIRMED', limit: 100 }))[0]).toMatchObject({ exitDecisionId: 'EXD-1', decisionType: 'SELL', parentDecisionId: 'QD-1' })
    const detail = await getExitDecision('EXD/1')
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/quant/exit-decisions', method: 'GET', params: { accountId: 'SIM-QTEST-01', date: '2026-12-02', status: 'CONFIRMED', limit: 100 } })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/exit-decisions/EXD%2F1', method: 'GET' })
    expect(detail.items[0]).toMatchObject({ action: 'SELL', avgCost: 53.8905, netReturn: 0.007084, detail: { nextCheck: 'INTRADAY_STOP_TAKE_OR_TIME_EXIT' } })
    expect(detail.parentDecision?.decisionId).toBe('QD-1')
    expect(detail.execution.orders[0]?.decisionId).toBe('QD-1')
    expect(detail.execution.fills[0]?.fillId).toBe('FILL-1')
  })

  it('分页使用真实 page/size/total，旧数组响应只标记限量而不伪造总数', async () => {
    requestMock.mockResolvedValueOnce({ items: [{ exitDecisionId: 'EXD-1', decisionType: 'SELL' }], total: 133, page: 2, size: 20 })
    const page = await getExitDecisionPage({ accountId: 'SIM-QTEST-01', page: 2, size: 20 })
    expect(page).toMatchObject({ total: 133, page: 2, size: 20, limited: false })
    expect(page.items).toHaveLength(1)
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/exit-decisions', method: 'GET', params: { accountId: 'SIM-QTEST-01', page: 2, size: 20 } })

    requestMock.mockResolvedValueOnce([{ exitDecisionId: 'EXD-1', decisionType: 'SELL' }])
    const legacy = await getExitDecisionPage({ page: 1, size: 20 })
    expect(legacy).toMatchObject({ total: null, page: 1, size: 1, limited: true })
  })

  it('创建与确认只使用约定写接口', async () => {
    requestMock.mockResolvedValue({})
    await createExitDecision({ parentDecisionId: 'QD/1', tradeDate: '2026-12-02', note: '单测' })
    await confirmExitDecision('EXD/1')
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/quant/exit-decisions', method: 'POST', data: { parentDecisionId: 'QD/1', tradeDate: '2026-12-02', note: '单测' } })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/exit-decisions/EXD%2F1/confirm', method: 'POST' })
  })
})
