import { beforeEach, describe, expect, it, vi } from 'vitest'

import { createQuantRule, getQuantIndustries, getQuantMembers, getQuantMetricValues, getQuantMetrics, getQuantMetricSeries, getQuantRuleRuns, getQuantRun, getQuantRules, runQuantRule, updateQuantRule } from '@/api/quant'
import type { QuantRulePayload } from '@/api/quant'
import { request } from '@/api/http'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('量化研究 API', () => {
  beforeEach(() => requestMock.mockReset())
  it('行业、成员、指标和单股指标值使用真实参数', async () => {
    requestMock.mockResolvedValueOnce([{ industryCode: 'SW21-MED', industryName: '医药生物', memberCount: 79 }]).mockResolvedValueOnce([{ code: '000423', name: '东阿阿胶' }]).mockResolvedValueOnce([{ metricCode: 'ROC20', unit: 'ratio', windowDays: 20 }]).mockResolvedValueOnce([{ metricCode: 'ROC20', value: 0.1 }])
    await getQuantIndustries(); await getQuantMembers('SW21-MED'); await getQuantMetrics(); await getQuantMetricValues('2026-12-22', '000423')
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/industry/members', method: 'GET', params: { industryCode: 'SW21-MED' } })
    expect(requestMock).toHaveBeenNthCalledWith(4, { url: '/quant/metrics/values', method: 'GET', params: { tradeDate: '2026-12-22', code: '000423' } })
  })
  it('规则列表保留 TRIGGER/SCORE 指标项', async () => {
    requestMock.mockResolvedValue([{ ruleId: 'R1', ruleName: '触发', ruleType: 'TRIGGER', logicOp: 'AND', items: [{ metricCode: 'RSI14', operator: '<', threshold1: 70 }] }, { ruleId: 'R2', ruleName: '评分', ruleType: 'SCORE', topN: 10, items: [{ metricCode: 'ROC20', weight: 30 }] }])
    const rules = await getQuantRules()
    expect(rules[0]?.items[0]).toMatchObject({ operator: '<', threshold1: 70 })
    expect(rules[1]?.items[0]).toMatchObject({ weight: 30 })
  })
  it('规则类型不被默认适配成 SCORE', async () => {
    requestMock.mockResolvedValue([{ ruleId: 'R-EXIT', ruleName: '退出', ruleType: 'EXIT', logicOp: 'AND', items: [] }])
    expect((await getQuantRules())[0]?.ruleType).toBe('EXIT')
  })
  it('运行历史与结果适配逐项 value/percentile 明细', async () => {
    requestMock.mockResolvedValueOnce([{ runId: 'QRUN-1', ruleId: 'R2', universeSize: 79, hitCount: 10, avgScore: 52.99 }]).mockResolvedValueOnce({ run: { runId: 'QRUN-1', ruleId: 'R2', universeSize: 79, hitCount: 10 }, results: [{ rankNo: 1, code: '603939', name: '益丰药房', score: 81.9, triggered: true, detail: { passed: true, items: [{ metricCode: 'ROC20', value: 0.115, percentile: 0.9177 }] } }] })
    await getQuantRuleRuns('R2', 100)
    const detail = await getQuantRun('QRUN-1')
    expect(detail.results[0]?.detail.passed).toBe(true)
    expect(detail.results[0]?.detail.items[0]).toMatchObject({ value: 0.115, percentile: 0.9177 })
  })
  it('指标时间序列透传区间与累计参数，保留 0 和 computedAt', async () => {
    requestMock.mockResolvedValue([{ tradeDate: '2026-12-22', metricCode: 'ROC20', code: '000423', value: 0, computedAt: '2026-12-23T22:10:58', cumulativeValue: 0.12 }])
    const series = await getQuantMetricSeries({ metricCode: 'ROC20', code: '000423', from: '2026-11-01', to: '2026-12-22', cumulative: true })
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/metrics/series', method: 'GET', params: { metricCode: 'ROC20', code: '000423', from: '2026-11-01', to: '2026-12-22', cumulative: true } })
    expect(series[0]).toMatchObject({ value: 0, cumulativeValue: 0.12, computedAt: '2026-12-23T22:10:58' })
  })
  it('规则保存和运行使用约定写请求', async () => {
    requestMock.mockResolvedValue({ run: { runId: 'QRUN-1', ruleId: 'R2' }, results: [] })
    const payload: QuantRulePayload = { ruleName: '评分', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'SW21-MED', description: '', status: 'DRAFT', topN: 10, items: [{ metricCode: 'ROC20', weight: 100 }] }
    await createQuantRule(payload); await updateQuantRule('R/2', payload); await runQuantRule('R/2', '2026-12-22')
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/quant/rules', method: 'POST', data: payload })
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/rules/R%2F2', method: 'PUT', data: payload })
    expect(requestMock).toHaveBeenNthCalledWith(3, { url: '/quant/rules/R%2F2/run', method: 'POST', params: { tradeDate: '2026-12-22' } })
  })
})
