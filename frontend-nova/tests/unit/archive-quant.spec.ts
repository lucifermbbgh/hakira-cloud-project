import { flushPromises, mount } from '@vue/test-utils'
import type { Component } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import quantModules from '@/archive/domains/quant'
import QuantCatalog from '@/archive/domains/quant/QuantCatalog.vue'
import QuantDecisions from '@/archive/domains/quant/QuantDecisions.vue'
import QuantRules from '@/archive/domains/quant/QuantRules.vue'
import QuantRuns from '@/archive/domains/quant/QuantRuns.vue'
import { conditionText, exitPolicyDetails, moneyText } from '@/archive/domains/quant/model'
import { getDecisionEvidence } from '@/api/decision360'
import type { DecisionEvidence } from '@/api/decision360'
import { getLatestResearchDate, getQuantDecisions, getQuantDecisionStats, getQuantIndustries, getQuantMembers, getQuantMetrics, getQuantMetricValues, getQuantRuleRuns, getQuantRules, getQuantRun } from '@/api/quant'
import type { QuantDecision, QuantIndustry, QuantMetric, QuantRule, QuantRun, QuantRunDetail } from '@/api/quant'
import type { TradeOrderDetail } from '@/api/trade'

vi.mock('@/api/quant', () => ({
  getLatestResearchDate: vi.fn(),
  getQuantDecisions: vi.fn(),
  getQuantDecisionStats: vi.fn(),
  getQuantIndustries: vi.fn(),
  getQuantMembers: vi.fn(),
  getQuantMetrics: vi.fn(),
  getQuantMetricValues: vi.fn(),
  getQuantRuleRuns: vi.fn(),
  getQuantRules: vi.fn(),
  getQuantRun: vi.fn(),
}))

vi.mock('@/api/decision360', () => ({ getDecisionEvidence: vi.fn() }))

const entry: ArchiveDirectoryEntry = {
  id: 'quant-test', title: '量化测试', english: 'QUANT TEST', domain: 'quant', sourcePath: '/quant/research', route: '/archive/module/quant-test', kind: 'module', description: '量化 Archive 单测',
}

const industries: QuantIndustry[] = [
  { industryCode: 'SW21-MED', industryName: '医药生物', standardCode: 'SW2021', parentCode: '', level: 1, memberCount: 1 },
]

const metrics: QuantMetric[] = [
  { metricCode: 'TREND_STRENGTH', metricName: '趋势强度', category: '趋势', direction: 'HIGHER', unit: 'ratio', windowDays: 60, formula: 'close / MA60 - 1', description: '收盘价相对60日均线的强度', version: '1', status: 'ACTIVE' },
  { metricCode: 'RSI14', metricName: '14日RSI', category: '超买超卖', direction: 'NEUTRAL', unit: 'point', windowDays: 14, formula: 'Wilder RSI(14)', description: '相对强弱指标', version: '1', status: 'ACTIVE' },
]

const rule: QuantRule = {
  ruleId: 'QR-MED-SCORE-V1-WITH-A-LONG-TECHNICAL-ID', ruleName: '医药趋势质量评分', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'SW21-MED', description: '趋势强度与RSI健康度综合评分', topN: 10, status: 'ACTIVE', version: 3, createdBy: 'researcher', createdAt: '2026-12-20 09:00:00', updatedAt: '2026-12-23 16:00:00',
  items: [
    { seq: 1, metricCode: 'TREND_STRENGTH', weight: 30 },
    { seq: 2, metricCode: 'RSI14', operator: '<', threshold1: 70 },
  ],
}

const run: QuantRun = {
  runId: 'QRUN-20261223-WITH-A-LONG-TECHNICAL-ID', ruleId: rule.ruleId, ruleVersion: 3, tradeDate: '2026-12-23', industryCode: 'SW21-MED', status: 'DONE', universeSize: 1, hitCount: 1, avgScore: 88.2, topN: 10, createdAt: '2026-12-23 16:10:00',
}

const runDetail: QuantRunDetail = {
  run,
  results: [{
    rankNo: 1, code: '600276', name: '恒瑞医药', score: 88.2, triggered: true,
    detail: { logic: 'AND', passed: true, items: [{ metricCode: 'TREND_STRENGTH', value: 0.125, percentile: 0.92, direction: 'HIGHER', weight: 30, pass: true }] },
  }],
}

const draftDecision: QuantDecision = {
  decisionId: 'QD-DRAFT', decisionDate: '2026-12-24', source: 'RULE', ruleId: rule.ruleId, ruleVersion: 3, runId: run.runId, accountId: 'SIM-001', totalBudget: 50000, maxItems: 5, status: 'DRAFT', dataCutoff: '2026-12-24 15:00:00', note: '待确认样本', exitPolicy: {}, createdAt: '2026-12-24 15:10:00', updatedAt: '2026-12-24 15:10:00',
}

const closedDecision: QuantDecision = {
  ...draftDecision,
  decisionId: 'QD-20261218-WITH-A-LONG-TECHNICAL-ID', decisionDate: '2026-12-18', totalBudget: 100000, maxItems: 10, status: 'CLOSED', dataCutoff: '2026-12-18 15:00:00', note: '关注趋势质量并控制单票权重', exitPolicy: { takeProfitNetPct: 0.005, stopLossPct: 0.03, stopRule: 'T+1_OPEN_GAP_OR_INTRADAY', timeExit: 'T+1_CLOSE' }, createdAt: '2026-12-18 15:10:00', updatedAt: '2026-12-23 16:30:00',
}

const order: TradeOrderDetail = {
  orderId: 'ORD-20261221-001', accountId: 'SIM-001', code: '600276', name: '恒瑞医药', side: 'BUY', orderType: 'MARKET', price: null, qty: '100', filledQty: '100', filledAmount: '5000', avgFillPrice: '50', remainingQty: '0', status: 'FILLED', tradeDate: '2026-12-21', tif: 'DAY', source: 'STRATEGY', strategy: closedDecision.decisionId, decisionId: closedDecision.decisionId, portfolioId: 'PF-1', executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-18', createdBy: 'researcher', rejectReason: '', createTime: '2026-12-21 09:30:00', updatedAt: '2026-12-21 09:30:01',
  fills: [{ fillId: 'FILL-001', orderId: 'ORD-20261221-001', accountId: 'SIM-001', code: '600276', name: '恒瑞医药', side: 'BUY', price: '50', qty: '100', amount: '5000', commission: '5', stampDuty: '0', transferFee: '0.1', costBasis: '50.051', tradeDate: '2026-12-21', tradeTime: '09:30:01', entryId: 'ENTRY-001', voucherNo: 'PZ-001' }],
}

const evidence: DecisionEvidence = {
  detail: {
    decision: closedDecision,
    items: [{ rankNo: 1, code: '600276', name: '恒瑞医药', score: 88.2, triggered: true, targetWeight: 0.1, plannedQty: 100, referencePrice: 49.5, estimatedAmount: 4950 }],
    review: {
      reviewId: 'REV-20261223-001', reviewDate: '2026-12-23', buyAmount: 5005.1, sellAmount: 5074.3, fees: 10.2, grossPnl: 74.3, netPnl: 74.3, netReturn: 0.0148, benchmarkReturn: 0.006, excessReturn: 0.0088, mae: -0.02, mfe: 0.03, openGapPct: 0.001, win: true, exitReason: 'T+1_CLOSE', followUp: 'NONE', followUpNote: '按计划完成退出', createdAt: '2026-12-23 16:30:00', orderCount: 1, fillCount: 1,
      items: [{ code: '600276', name: '恒瑞医药', buyQty: 100, sellQty: 100, buyAvgPrice: 50, sellAvgPrice: 50.8, buyAmount: 5000, sellAmount: 5080, buyFees: 5.1, sellFees: 5.1, netPnl: 74.3, netReturn: 0.0148, mae: -0.02, mfe: 0.03, openGapPct: 0.001 }],
    },
    legacy: false,
  },
  rule,
  run: runDetail,
  orders: [order],
  legacyCompat: null,
}

function mountModule(component: Component) {
  return mount(component, { props: { entry } })
}

async function settle(): Promise<void> {
  await flushPromises()
  await flushPromises()
}

describe('Archive OS quant research modules', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    vi.mocked(getQuantIndustries).mockResolvedValue(industries)
    vi.mocked(getQuantMetrics).mockResolvedValue(metrics)
    vi.mocked(getLatestResearchDate).mockResolvedValue('2026-12-23')
    vi.mocked(getQuantMembers).mockResolvedValue([{ code: '600276', name: '恒瑞医药', industryCode: 'SW21-MED' }])
    vi.mocked(getQuantMetricValues).mockResolvedValue([{ metricCode: 'TREND_STRENGTH', value: 0.125 }, { metricCode: 'RSI14', value: 55 }])
    vi.mocked(getQuantRules).mockResolvedValue([rule])
    vi.mocked(getQuantRuleRuns).mockResolvedValue([run])
    vi.mocked(getQuantRun).mockResolvedValue(runDetail)
    vi.mocked(getQuantDecisions).mockResolvedValue([draftDecision, closedDecision])
    vi.mocked(getQuantDecisionStats).mockResolvedValue({ decisions: 2, reviewed: 1, winRate: 1, cumulativeNetPnl: 74.3, cumulativeFees: 10.2, avgNetReturn: 0.0148, avgExcessReturn: 0.0088, profitFactor: 2.4, maxDrawdownPct: -0.02 })
    vi.mocked(getDecisionEvidence).mockResolvedValue(evidence)
  })

  it('registers exactly the four quant archive ids', () => {
    expect(Object.keys(quantModules).sort()).toEqual(['quant-catalog', 'quant-decisions', 'quant-rules', 'quant-runs'])
  })

  it('formats weights, thresholds, money and exit policy without inventing values', () => {
    expect(conditionText({ metricCode: 'RSI14', operator: '<', threshold1: 70 })).toBe('小于 70')
    expect(moneyText(74.3, true)).toBe('+¥ 74.30')
    expect(exitPolicyDetails({ stopLossPct: 0.03, timeExit: 'T+1_CLOSE' })).toEqual([
      { label: '止损阈值', value: '3.00%' },
      { label: '到期退出方式', value: '次一交易日收盘退出' },
    ])
  })

  it('reads industry members and dated metric values with Chinese names', async () => {
    const wrapper = mountModule(QuantCatalog)
    await settle()
    expect(wrapper.attributes('data-testid')).toBe('archive-domain-module')
    expect(wrapper.attributes('data-module-id')).toBe('quant-catalog')
    expect(wrapper.text()).toContain('医药生物')
    expect(wrapper.text()).toContain('恒瑞医药')
    expect(wrapper.text()).toContain('趋势强度')
    expect(wrapper.text()).toContain('0.125')
    expect(wrapper.text()).toContain('2026-12-23')
    expect(getQuantMembers).toHaveBeenCalledWith('SW21-MED')
    expect(getQuantMetricValues).toHaveBeenCalledWith('2026-12-23', '600276')
  })

  it('shows rule names, metric conditions, weights and versions in the blueprint', async () => {
    const wrapper = mountModule(QuantRules)
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('quant-rules')
    expect(wrapper.get('[data-testid="rule-record"] strong').text()).toBe('医药趋势质量评分')
    expect(wrapper.get('[data-testid="rule-blueprint"]').text()).toContain('趋势强度')
    expect(wrapper.get('[data-testid="rule-blueprint"]').text()).toContain('30 分')
    expect(wrapper.get('[data-testid="rule-blueprint"]').text()).toContain('小于 70')
    expect(wrapper.get('[data-testid="rule-blueprint"]').text()).toContain('v3')
  })

  it('reads limited run history and expandable itemized ranking evidence', async () => {
    const wrapper = mountModule(QuantRuns)
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('quant-runs')
    expect(getQuantRuleRuns).toHaveBeenCalledWith(rule.ruleId, 100)
    expect(getQuantRun).toHaveBeenCalledWith(run.runId)
    expect(wrapper.text()).toContain('LIMIT 100')
    expect(wrapper.text()).toContain('非分页结果')
    expect(wrapper.get('[data-testid="run-results"]').text()).toContain('恒瑞医药')
    expect(wrapper.get('[data-testid="run-results"]').text()).toContain('第 1 名')
    expect(wrapper.get('[data-testid="run-results"]').text()).toContain('88.2')
    await wrapper.get('button[aria-label="展开或收起记录详情"]').trigger('click')
    expect(wrapper.text()).toContain('92.00%')
    expect(wrapper.text()).toContain('30 分')
  })

  it('prefers a real CLOSED decision and renders budget, buy plan and review evidence', async () => {
    const wrapper = mountModule(QuantDecisions)
    await settle()
    expect(wrapper.attributes('data-module-id')).toBe('quant-decisions')
    expect(getQuantDecisions).toHaveBeenCalledWith({ limit: 100 })
    expect(getDecisionEvidence).toHaveBeenCalledWith(closedDecision.decisionId)
    expect(wrapper.get('[data-testid="decision-stats"]').text()).toContain('74.30')
    expect(wrapper.get('[data-testid="decision-evidence"]').text()).toContain('医药趋势质量评分')
    expect(wrapper.get('[data-testid="decision-evidence"]').text()).toContain('关注趋势质量并控制单票权重')
    expect(wrapper.get('[data-testid="decision-evidence"]').text()).toContain('¥ 100,000.00')
    expect(wrapper.get('[data-testid="decision-items"]').text()).toContain('恒瑞医药')
    expect(wrapper.get('[data-testid="decision-review"]').text()).toContain('+¥ 74.30')
    expect(wrapper.get('[data-testid="decision-review"]').text()).toContain('按计划完成退出')
    expect(wrapper.text()).toContain('LIMIT 100')
    expect(wrapper.text()).toContain('非分页结果')
  })

  it('renders MANUAL rule and run as not applicable while retaining explicit orders', async () => {
    const manual: QuantDecision = { ...draftDecision, decisionId: 'QD-MANUAL', source: 'MANUAL', ruleId: null, ruleVersion: null, runId: null, maxItems: null, status: 'CONFIRMED' }
    const linked: TradeOrderDetail = { ...order, orderId: 'ORD-MANUAL', decisionId: 'QD-MANUAL', fills: [] }
    vi.mocked(getQuantDecisions).mockResolvedValue([manual])
    vi.mocked(getDecisionEvidence).mockResolvedValue({
      detail: { decision: manual, items: evidence.detail.items, review: null, legacy: false },
      rule: null,
      run: null,
      orders: [linked],
      legacyCompat: null,
    })
    const wrapper = mountModule(QuantDecisions)
    await settle()
    expect(wrapper.get('[data-testid="quant-rule-evidence"]').text()).toContain('手工决策 · 规则不适用')
    expect(wrapper.get('[data-testid="quant-run-evidence"]').text()).toContain('手工决策 · 运行不适用')
    expect(wrapper.get('[data-testid="decision-orders"]').text()).toContain('ORD-MANUAL')
  })

  it('keeps request failures visible and offers a retry', async () => {
    vi.mocked(getQuantRules).mockRejectedValue(new Error('量化网关不可用'))
    const wrapper = mountModule(QuantRules)
    await settle()
    expect(wrapper.get('[role="alert"]').text()).toContain('量化网关不可用')
    expect(wrapper.get('[role="alert"] button').text()).toContain('重新读取')
  })

  it('renders a real empty state instead of fabricated records', async () => {
    vi.mocked(getQuantRules).mockResolvedValue([])
    const wrapper = mountModule(QuantRules)
    await settle()
    expect(wrapper.get('[data-testid="archive-empty-state"]').text()).toContain('当前没有量化规则档案')
    expect(wrapper.find('[data-testid="rule-record"]').exists()).toBe(false)
  })
})
