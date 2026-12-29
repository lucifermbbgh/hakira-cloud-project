import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import type { Decision360Candidate, Decision360Calculation, DecisionRuleEvaluation, QuantMetric } from '@/api/quant'
import DecisionCandidateEvaluation from '@/components/quant/DecisionCandidateEvaluation.vue'

const candidate: Decision360Candidate = { code: '688617', name: '惠泰医疗', rankNo: 4, score: 82.34, triggered: true, selected: true, orderable: false, reasonCode: 'SELECTED', reason: 'plannedQty=0，无法委托' }
const calculation: Decision360Calculation = { code: '688617', targetWeight: 0.095, targetAmount: 9500, referencePrice: 291.31, plannedQty: 0, estimatedAmount: 0, inputs: { totalBudget: 100000, targetWeight: 0.095, referencePrice: 291.31, lotSize: 100 } }
const metrics: QuantMetric[] = [{ metricCode: 'ROC20', metricName: '20日动量', category: '动量', direction: 'HIGHER', unit: 'ratio', windowDays: 20, formula: 'close / close[t-20] - 1', description: '', version: 'v1', status: 'ACTIVE' }]
const baseProps = {
  candidate, calculation, metrics,
  rule: { ruleId: 'QR-MED-SCORE-V1', ruleName: '医药趋势质量评分', ruleVersion: 1, ruleType: 'SCORE', topN: 10 },
  factor: { code: candidate.code, name: candidate.name, selected: true, rankNo: 4, score: 82.34, triggered: true, items: [{ metricCode: 'ROC20', rawValue: 0.059386, percentile: 0.9177, direction: 'HIGHER', weight: 25, contributionPoints: 22.9425, contributionShare: 0.2785 }] },
  constraints: { lotSize: 100, executionPolicy: 'NEXT_OPEN', tif: 'DAY' },
}

describe('候选多规则与约束评价', () => {
  it('当前单评分规则与预算约束分别展示，并直接解释一手金额否决', () => {
    const wrapper = mount(DecisionCandidateEvaluation, { props: baseProps, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } } })
    expect(wrapper.text()).toContain('当前只有一条评分规则')
    expect(wrapper.text()).toContain('评分 82.34/100，排名第 4')
    expect(wrapper.text()).toContain('进入 Top 10，评分入选；仍需检查下单约束')
    expect(wrapper.text()).toContain('一手 100 股金额 29,131.00 元 > 目标金额 9,500.00 元，预算不足，不可下单')
    expect(wrapper.findAll('.candidate-evaluation-card')).toHaveLength(2)
  })

  it('支持后端多条规则通过、否决和信息不足，不合并 ruleId', async () => {
    const evaluations: DecisionRuleEvaluation[] = [
      { candidateCode: candidate.code, ruleId: 'QR-SCORE', ruleName: '评分规则甲', ruleType: 'SCORE', outcome: 'PASS', reason: '排名通过', metrics: [{ metricCode: 'ROC20', value: 0.059386, percentile: 0.9177, weight: 25 }] },
      { candidateCode: candidate.code, ruleId: 'QR-TRIGGER', ruleName: '流动性和趋势否决规则', ruleType: 'TRIGGER', outcome: 'VETO', reason: '阈值未通过', metrics: [{ metricCode: 'ROC20', value: 0.059386, operator: '>', threshold1: 0.1, pass: false }] },
      { candidateCode: candidate.code, ruleId: 'QR-RISK', ruleName: '风险信息规则', ruleType: 'RISK', outcome: 'INSUFFICIENT', reason: '缺少实时风险快照' },
    ]
    const wrapper = mount(DecisionCandidateEvaluation, { props: { ...baseProps, evaluations }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    expect(wrapper.text()).toContain('展示 3 条后端规则/约束评价')
    expect(wrapper.text()).toContain('评分规则甲')
    expect(wrapper.text()).toContain('流动性和趋势否决规则')
    expect(wrapper.text()).toContain('风险信息规则')
    expect(wrapper.text()).toContain('缺少实时风险快照')
    expect(wrapper.findAll('.candidate-evaluation-card')).toHaveLength(3)
    wrapper.unmount()
  })
})
