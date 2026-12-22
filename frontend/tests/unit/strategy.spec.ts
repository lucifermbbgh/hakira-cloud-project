import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getStrategyDecisions, getStrategyEquity, getStrategyFills, getStrategyRun, getStrategyRuns, getTradeOpsLogs, getTradeOpsOverview } from '@/api/strategy'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('二期策略与运营 API', () => {
  beforeEach(() => requestMock.mockReset())
  it('策略列表保留限量与筛选参数并适配汇总', async () => {
    requestMock.mockResolvedValue([{ runId: 'BT-1', strategy: 'etf_momentum', mode: 'BACKTEST', totalReturn: -0.074, benchmarkReturn: -0.2, latestSignal: { event: 'rebalance_signal' } }])
    const runs = await getStrategyRuns({ strategy: 'etf_momentum', mode: 'BACKTEST', limit: 100 })
    expect(runs[0]).toMatchObject({ runId: 'BT-1', totalReturn: -0.074, latestSignal: { event: 'rebalance_signal' } })
    expect(requestMock).toHaveBeenCalledWith({ url: '/trade/strategy/runs', method: 'GET', params: { strategy: 'etf_momentum', mode: 'BACKTEST', limit: 100 } })
  })
  it('详情从 summary/window 兼容读取指标', async () => {
    requestMock.mockResolvedValue({ runId: 'BT-1', strategy: 'etf_momentum', summary: { final_equity: '185194.79', total_return: -0.074, benchmark_total_return: -0.2 }, window: { start: '2026-06-22', end: '2026-12-14', trading_days: 120 }, params: { top_n: 3 } })
    const run = await getStrategyRun('BT-1')
    expect(run.finalEquity).toBe('185194.79')
    expect(run.windowStart).toBe('2026-06-22')
    expect(run.tradingDays).toBe(120)
  })
  it('净值、成交和决策分别使用独立查询端点', async () => {
    requestMock.mockResolvedValueOnce([{ date: '2026-06-22', strategyNav: 100, benchmarkNav: 100 }]).mockResolvedValueOnce([{ fillId: 'F1', side: 'BUY' }]).mockResolvedValueOnce([{ date: '2026-06-22', event: 'rebalance', detail: {} }])
    await getStrategyEquity('BT/1'); await getStrategyFills('BT/1'); await getStrategyDecisions('BT/1')
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/trade/strategy/runs/BT%2F1/equity', method: 'GET' })
    expect(requestMock).toHaveBeenNthCalledWith(3, { url: '/trade/strategy/runs/BT%2F1/decisions', method: 'GET' })
  })
  it('运营概览与日志使用真实字段', async () => {
    requestMock.mockResolvedValueOnce({ ordersByStatus: { FILLED: 139 }, orderTotal: 148, accounts: 2, strategyRuns: 7, recentOps: [] }).mockResolvedValueOnce([{ id: 1, action: 'ORDER_CREATED' }])
    await expect(getTradeOpsOverview()).resolves.toMatchObject({ orderTotal: 148, ordersByStatus: { FILLED: 139 } })
    await getTradeOpsLogs({ action: 'ORDER_CREATED', limit: 200 })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/trade/ops/logs', method: 'GET', params: { action: 'ORDER_CREATED', limit: 200 } })
  })
})
