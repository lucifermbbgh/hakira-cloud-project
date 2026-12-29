import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getBrinsonAttribution, getPortfolioEvaluation, getTcaSummary } from '@/api/evaluation'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('组合评价、Brinson 与 TCA API', () => {
  beforeEach(() => requestMock.mockReset())

  it('组合评价保留短样本和资本流口径', async () => {
    const params = { accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29', benchmarkCode: 'IDX-000300', riskFreeRate: 0 }
    requestMock.mockResolvedValue({ standard: 'EVAL_STD_V2', sampleDays: 21, metrics: { twr: -0.00157104, informationRatio: 7.4415528064 }, warnings: ['RISK_FREE_RATE_ZERO_ASSUMED'], daily: [] })
    const result = await getPortfolioEvaluation(params)
    expect(result.sampleDays).toBe(21)
    expect(result.warnings).toContain('RISK_FREE_RATE_ZERO_ASSUMED')
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/research/evaluations/v2/portfolio', method: 'GET', params })
  })

  it('Brinson 保留内部非官方基准、静态成员和现金 sector', async () => {
    const params = { accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29' }
    requestMock.mockResolvedValue({ benchmark: { official: false, investable: false, membershipAsOf: '2026-12-23' }, sectors: [{ industryCode: 'CASH', industryName: '现金' }], warnings: ['BENCHMARK_INTERNAL_NOT_OFFICIAL'] })
    const result = await getBrinsonAttribution(params)
    expect(result.benchmark.official).toBe(false)
    expect(result.benchmark.membershipAsOf).toBe('2026-12-23')
    expect(result.sectors[0]?.industryCode).toBe('CASH')
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/research/attributions/brinson', method: 'GET', params })
  })

  it('TCA 不将 INTRADAY_BF 的 null 滑点改成 0', async () => {
    const params = { accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29', asOf: '2026-12-29' }
    requestMock.mockResolvedValue({ byPolicy: [{ policy: 'NEXT_OPEN', qtyWeightedAverageSlippageBps: 0 }, { policy: 'INTRADAY_BF', qtyWeightedAverageSlippageBps: null, implementationShortfallAmount: null }] })
    const result = await getTcaSummary(params)
    expect(result.byPolicy[0]?.qtyWeightedAverageSlippageBps).toBe(0)
    expect(result.byPolicy[1]?.qtyWeightedAverageSlippageBps).toBeNull()
    expect(result.byPolicy[1]?.implementationShortfallAmount).toBeNull()
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/research/tca/summary', method: 'GET', params })
  })
})
