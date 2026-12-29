import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import type { BrinsonAttribution, PortfolioEvaluation, TcaSummary } from '@/api/evaluation'
import type { FactorValidationEvidence, FeedbackSummary } from '@/api/feedback'
import BrinsonAttributionPanel from '@/components/feedback/BrinsonAttributionPanel.vue'
import FactorValidationAlert from '@/components/feedback/FactorValidationAlert.vue'
import FeedbackSummaryCard from '@/components/feedback/FeedbackSummaryCard.vue'
import PortfolioEvaluationPanel from '@/components/feedback/PortfolioEvaluationPanel.vue'
import TcaSummaryPanel from '@/components/feedback/TcaSummaryPanel.vue'

const summary: FeedbackSummary = {
  accountId: 'SIM-QTEST-01', scopeType: 'STOCK', scopeId: '600285', windowDays: 20, requestedAsOf: '2026-12-29', definitionVersion: 'FEEDBACK_V1', asOfDate: '2026-12-29', status: 'OK', sampleCount: 20, fromDate: '2026-12-07', toDate: '2026-12-29', sourceDigest: 'digest', sourceReviewIds: ['QRV-1'],
  metrics: { reviewCount: 20, winRate: 0.6, netPnl: 561.63, netReturn: 0.00791343, profitFactor: 1.89341902, avgWin: 99.18833333, avgLoss: -78.57875, lossStreak: 2, stopLossCount: 0, pctStopped: 0, daysSinceLastLoss: 0 },
}
const evidence: FactorValidationEvidence = {
  validation: { validationId: 'VL-1', panelId: 'FP-1', metricCode: 'FB_WIN_RATE_20D', dateFrom: '2026-12-07', dateTo: '2026-12-29', horizons: [1, 5, 20], sampleStatus: 'INSUFFICIENT', warnings: [{ code: 'INSUFFICIENT_SAMPLE', message: 'n_dates<min_dates', horizonDays: 20 }], limitations: ['FACTOR_VALIDATION_DESCRIPTIVE_ONLY'], status: 'SUCCESS', horizonSummaries: [{ horizonDays: 5, nDates: 9, nObs: 215, meanRankIc: 0.1513785, sampleStatus: 'ADEQUATE', reasons: {} }, { horizonDays: 20, nDates: 0, nObs: 0, meanRankIc: null, sampleStatus: 'INSUFFICIENT', reasons: { NO_FORWARD_WINDOW: 17 } }] },
  panel: { panelId: 'FP-1', metricCode: 'FB_WIN_RATE_20D', metricName: '反馈胜率20D', tradeDayCount: 17, universeSize: 5214, rowCount: 88638, okCount: 425, missingCount: 88213, coverageRatio: 0.0048, warnings: [], limitations: [], status: 'SUCCESS' },
}

describe('反馈工作区组件语义', () => {
  it('反馈卡区分 MANUAL 造成的止损 0 与无数据空态', async () => {
    const wrapper = mount(FeedbackSummaryCard, { props: { summary, title: '600285' }, global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('60.00%')
    expect(wrapper.text()).toContain('561.63')
    expect(wrapper.text()).toContain('exit_reason 全为 MANUAL')
    const empty = mount(FeedbackSummaryCard, { props: { summary: { ...summary, status: 'NO_FEEDBACK_DATA', sampleCount: 0, asOfDate: null, fromDate: null, toDate: null, metrics: { reviewCount: null, winRate: null, netPnl: null, netReturn: null, profitFactor: null, avgWin: null, avgLoss: null, lossStreak: null, stopLossCount: null, pctStopped: null, daysSinceLastLoss: null } }, title: '空样例' }, global: { plugins: [ElementPlus] } })
    expect(empty.text()).toContain('不显示 0% 胜率')
    expect(empty.find('.feedback-metric-grid').exists()).toBe(false)
  })

  it('顶层展示 INSUFFICIENT、覆盖率与 h5/h20 证据，不冒充有效因子', async () => {
    const wrapper = mount(FactorValidationAlert, { props: { evidence: [evidence] }, global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('INSUFFICIENT')
    expect(wrapper.text()).toContain('0.48%')
    expect(wrapper.text()).toContain('9 日 / 215 观测')
    expect(wrapper.text()).toContain('NO_FORWARD_WINDOW')
    expect(wrapper.text()).toContain('不能显示为“有效因子”或晋级生产')
  })

  it('TCA 的 NEXT_OPEN 为 0bps，INTRADAY_BF 不可比价为 --', async () => {
    const data = {
      overview: { orderCount: 594, orderFillRate: 0.98148148, quantityFillRate: 0.99495413, buyPlanFillRate: 1, filledOrderCount: 583, cancelledOrderCount: 11, requestedQty: 218000, filledQty: 216900, plannedBuyQty: 109500, filledBuyQtyVsPlan: 109500, feeAmount: 3151.99, turnoverRate: 1.2, averageEquity: 1998639.68 },
      byPolicy: [{ policy: 'NEXT_OPEN', orderFillRate: 1, quantityFillRate: 1, qtyWeightedAverageSlippageBps: 0, implementationShortfallAmount: 0, feeAmount: 2324.53, benchmarkStatus: 'DAILY_OPEN' }, { policy: 'INTRADAY_BF', orderFillRate: 1, quantityFillRate: 1, qtyWeightedAverageSlippageBps: null, implementationShortfallAmount: null, feeAmount: 700, benchmarkStatus: 'NO_INDEPENDENT_BENCHMARK' }],
      bySide: [], slippage: { benchmark: 'market_daily_bar.open', comparableOrderCount: 434, coverageOfFilledStrategyOrders: 0.7444, qtyWeightedAverageSlippageBps: 0, implementationShortfallAmount: 0, definition: 'signed adverse cost', bySide: [] },
      decisionReference: { basis: 'informational', note: 'INFORMATIONAL_ONLY', orderCount: 294, qty: 109500, adverseMoveAmount: -1083, qtyWeightedMoveBps: -9.1733 }, unfilledReasons: [], warnings: ['INTRADAY_BF_NO_INDEPENDENT_BENCHMARK'],
    } as TcaSummary
    const wrapper = mount(TcaSummaryPanel, { props: { data }, global: { plugins: [ElementPlus] } })
    await flushPromises()
    const rows = wrapper.findAll('.el-table__body tbody tr')
    expect(rows[0]?.text()).toContain('0.00 bps')
    expect(rows[1]?.text()).toContain('--')
    expect(rows[1]?.text()).not.toContain('0.00 bps')
  })

  it('Brinson 明示内部非官方静态基准与现金 sector', async () => {
    const data = {
      benchmark: { benchmarkCode: 'INTERNAL_EW_50_50', benchmarkName: '内部医药/银行 50/50 行业等权政策基准', official: false, investable: false, membershipAsOf: '2026-12-23' },
      summary: { usedDays: 20, portfolioReturnCompounded: 0.0008432574, benchmarkReturnCompounded: 0.0077310416, excessReturnCompounded: -0.0068877842, allocationEffect: -0.0082957248, selectionEffect: 0.0360431945, interactionEffect: -0.0348007541, totalEffect: -0.0070532844, linkingGap: 0.0001655002 },
      sectors: [{ industryCode: 'CASH', industryName: '现金', averagePortfolioWeight: 0.9333, averageBenchmarkWeight: 0, allocationEffect: -0.007881, selectionEffect: 0, interactionEffect: 0, totalEffect: -0.007881, days: 20 }],
      methodology: { model: 'BRINSON_FACHLER', weightBasis: 'opening', allocation: '(wp-wb)', selection: 'wb', interaction: '(wp-wb)', cashSector: 'cash', linking: 'daily' },
      dataQuality: { weightsMinSum: 1, weightsMaxSum: 1, cashReconciles: true, skippedDates: [] }, daily: [], warnings: ['BENCHMARK_INTERNAL_NOT_OFFICIAL', 'INDUSTRY_MEMBERSHIP_STATIC', 'BRINSON_RETURNS_GROSS_OF_FEES'],
    } as BrinsonAttribution
    const wrapper = mount(BrinsonAttributionPanel, { props: { data }, global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('非官方、不可交易')
    expect(wrapper.text()).toContain('2026-12-23')
    expect(wrapper.text()).toContain('现金')
    expect(wrapper.text()).toContain('BRINSON_RETURNS_GROSS_OF_FEES')
  })

  it('组合评价展示短样本限制与完整 warnings', async () => {
    const data = {
      sampleDays: 21, fromDate: '2026-12-01', toDate: '2026-12-29', benchmark: { benchmarkCode: 'IDX-000300' }, assumptions: { riskFreeRateAnnual: 0, returnBasis: 'DAILY_TWR', capitalInjectionTreatment: 'PRE_PERIOD' },
      opening: { date: '2026-11-30', equity: 2000000 }, closing: { equity: 1996857.92, cash: 1930146.92, positionValue: 66711 },
      metrics: { sampleDays: 21, twr: -0.00157104, annualizedReturn: -0.0186904311, annualizedVolatility: 0.0079543741, sharpeRatio: -2.3680652962, sortinoRatio: -3.4192498371, calmarRatio: -5.0699501312, maxDrawdown: 0.0036865118, maxDrawdownDurationDays: 17, benchmarkTwr: -0.0491721597, excessReturn: 0.0476011197, annualizedExcessReturn: 0.4352718131, informationRatio: 7.4415528064 },
      dataQuality: { fillCount: 603, sampleDays: 21, priceMissingCount: 0, benchmarkMissingCount: 0, computedCash: 1930146.92, accountCash: 1930146.92, cashReconciles: true, cashReconcileNote: '' }, capitalFlows: [], warnings: ['RISK_FREE_RATE_ZERO_ASSUMED'], daily: [],
    } as PortfolioEvaluation
    const wrapper = mount(PortfolioEvaluationPanel, { props: { data }, global: { plugins: [ElementPlus], stubs: { BaseChart: true } } })
    expect(wrapper.text()).toContain('21 个交易日的短样本')
    expect(wrapper.text()).toContain('-0.16%')
    expect(wrapper.text()).toContain('RISK_FREE_RATE_ZERO_ASSUMED')
  })
})
