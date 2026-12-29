import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getFeedbackGatePreview } from '@/api/feedback'
import { getQuantRuleRuns } from '@/api/quant'
import FeedbackGatePanel from '@/components/feedback/FeedbackGatePanel.vue'

vi.mock('@/api/feedback', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/feedback')>()
  return { ...actual, getFeedbackGatePreview: vi.fn() }
})
vi.mock('@/api/quant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/quant')>()
  return { ...actual, getQuantRuleRuns: vi.fn() }
})
const gateMock = vi.mocked(getFeedbackGatePreview)
const runsMock = vi.mocked(getQuantRuleRuns)
const candidate = {
  code: '002142', name: '宁波银行', rankNo: 8, score: 63.2, wouldBlock: true, gateDecision: 'WOULD_BLOCK', blockReasons: [{ message: '连续亏损 3 >= 2', metric: 'FB_LOSS_STREAK', threshold: 2, value: 3 }],
  feedback: { asOfDate: '2026-12-25', requestedAsOf: '2026-12-25', status: 'OK', sampleCount: 3, fromDate: '2026-12-18', toDate: '2026-12-23', sourceDigest: 'digest', metrics: { reviewCount: 3, winRate: 0, netPnl: -30, netReturn: -0.01, profitFactor: 0, avgWin: 0, avgLoss: -10, lossStreak: 3, stopLossCount: 0, pctStopped: 0, daysSinceLastLoss: 0 } },
  subsequentOutcome: { status: 'KNOWN_REVIEW_LOOKBACK', reviewCount: 2, winCount: 1, netPnl: 12.34, winRate: 0.5, basis: 'POST_HOC_REVIEW_ITEMS_BY_CODE_NOT_A_PORTFOLIO_RETURN', retrospectiveOnly: true },
}
const preview = {
  accountId: 'SIM-QTEST-01', ruleId: 'QR-BANK-SCORE-V1', date: '2026-12-25', runId: 'QRUN-1', ruleVersion: 1, topN: 10, candidateCount: 1, windowDays: 20, definitionVersion: 'FEEDBACK_V1', outcomeAsOf: '2026-12-29', shadowOnly: true, productionPolicy: false,
  thresholds: { lossStreakThreshold: 2, source: 'QUERY_INPUT_NOT_PRODUCTION' }, candidates: [candidate],
  comparison: { basis: 'CANDIDATE_STOCK_LEVEL_POST_HOC_LOOKBACK_NOT_PORTFOLIO_PNL', blocked: { candidateCount: 1, candidatesWithOutcome: 1, reviewCount: 2, winCount: 1, netPnl: 12.34, winRate: 0.5 }, unblocked: { candidateCount: 0, candidatesWithOutcome: 0, reviewCount: 0, winCount: 0, netPnl: 0, winRate: null } },
  warnings: ['SHADOW_ONLY_NOT_PRODUCTION_POLICY', 'RETROSPECTIVE_OUTCOMES'],
}

describe('反馈闸门 Shadow 面板', () => {
  beforeEach(() => { gateMock.mockReset(); runsMock.mockReset(); runsMock.mockResolvedValue([{ tradeDate: '2026-12-25' }] as any); gateMock.mockResolvedValue(preview); document.body.innerHTML = '' })
  it('默认使用最近运行日期并明确 Shadow 与事后回看边界', async () => {
    const wrapper = mount(FeedbackGatePanel, { props: { accountId: 'SIM-QTEST-01', outcomeAsOf: '2026-12-29', rules: [{ ruleId: 'QR-BANK-SCORE-V1', ruleName: '银行评分', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'SW21-BANK', description: '', status: 'ACTIVE', items: [] }] }, global: { plugins: [ElementPlus] }, attachTo: document.body })
    await flushPromises()
    expect(gateMock).toHaveBeenCalledWith({ accountId: 'SIM-QTEST-01', ruleId: 'QR-BANK-SCORE-V1', date: '2026-12-25', window: 20, lossStreakThreshold: 2, outcomeAsOf: '2026-12-29' })
    expect(wrapper.text()).toContain('SHADOW ONLY · NOT PRODUCTION')
    expect(wrapper.text()).toContain('WOULD_BLOCK')
    expect(wrapper.text()).toContain('不是组合收益')
    await wrapper.findAll('button').find((button) => button.text() === '查看')?.trigger('click')
    await flushPromises()
    expect(document.body.textContent).toContain('retrospectiveOnly=true')
    expect(document.body.textContent).toContain('连续亏损 3 >= 2')
    expect(document.body.textContent).toContain('12.34')
    wrapper.unmount()
  })
})
