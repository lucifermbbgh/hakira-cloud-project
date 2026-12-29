import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import type { Decision360 } from '@/api/quant'
import DecisionSnapshotEvidence from '@/components/quant/DecisionSnapshotEvidence.vue'

const data: Decision360 = {
  generatedAt: '2026-12-28T23:05:11', decisionId: 'QD-RULE', legacy: false, formalEligible: false,
  decision: { source: 'RULE', status: 'DRAFT', totalBudget: 100000, backfill: true },
  items: [{ rankNo: 1, code: '688617', name: '惠泰医疗', score: 82.34, triggered: true, targetWeight: 0.095, plannedQty: 0, referencePrice: 291.31, estimatedAmount: 0 }],
  precheck: { state: 'NOT_READY', canReview: false, canCancel: true, primaryBlocker: 'NOT_CONFIRMED', blockers: [], warnings: [], counts: { plannedQty: 0 } },
  decisionDoc: {
    completeness: { frozen: false, memoFrozen: false }, memo: null, provenance: { question: 'RULE_METADATA', assumptions: 'MISSING' },
    snapshot: {
      schemaVersion: 'a2-snapshot-v1', captureStage: 'BACKFILL', contentHash: 'abc', dataCutoff: '2026-11-30T15:00:00', createdAt: '2026-12-28T23:05:11', frozenAt: null,
      universe: { type: 'RULE_RUN', industryCode: 'SW21-MED', size: 1, runId: 'QRUN-1' },
      rule: { ruleId: 'QR-MED-SCORE-V1', ruleVersion: 1, currentVersion: 1, ruleName: '真实规则', ruleType: 'SCORE', definitionComplete: true, topN: 10, items: [{ metricCode: 'ROC20', weight: 25 }] },
      metrics: [{ metricCode: 'ROC20', metricName: '20日动量', category: '动量', direction: 'HIGHER', unit: 'ratio', windowDays: 20, formula: 'close / close[t-20] - 1', description: '', version: 'v1', status: 'ACTIVE' }],
      factorTrace: [{ code: '600566', name: '济川药业', selected: true, rankNo: 1, score: 84.64, triggered: true, traceStatus: 'COMPLETE', items: [{ metricCode: 'ROC20', rawValue: 0.068354, percentile: 0.943, direction: 'HIGHER', weight: 25, contributionPoints: 23.575, contributionShare: 0.278541, pass: null }] }],
      candidates: [{ code: '688617', name: '惠泰医疗', selected: true, orderable: false, reasonCode: 'SELECTED', reason: 'plannedQty=0，无法委托', rankNo: 1, score: 82.34 }],
      calculation: [{ code: '688617', targetWeight: 0.095, targetAmount: 9500, referencePrice: 291.31, plannedQty: 0, estimatedAmount: 0, formula: 'plannedQty=floor(targetAmount/(referencePrice×lotSize))×lotSize', inputs: { totalBudget: 100000, targetWeight: 0.095, referencePrice: 291.31, lotSize: 100 }, rounding: 'qty DOWN to lot' }],
      constraints: { totalBudget: 100000, lotSize: 100, targetWeight: 0.095, exitPolicy: { stopLossPct: 0.03 } },
      sourceRefs: [], unknowns: [{ field: 'metrics.definition', reason: 'METRIC_DEFINITION_VERSION_UNVERIFIED', detail: '快照仅存创建时当前行' }], roundingNote: '评分舍入说明',
    },
  },
  execution: { linked: false, orders: [], fills: [], vouchers: [], voucherGaps: [], auditLog: [] }, timeline: [], missing: [], reviewAudits: [], legacyCompat: null,
}

describe('Decision 360 规则快照', () => {
  it('展示真实因子贡献、零数量原因和数量计算，不把评分贡献解释为盈亏', async () => {
    const wrapper = mount(DecisionSnapshotEvidence, { props: { data }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    await nextTick()
    expect(wrapper.text()).toContain('真实规则')
    expect(wrapper.text()).toContain('历史回补快照')
    expect(wrapper.text()).toContain('人工决策说明书未记录')
    await wrapper.findAll('.el-tabs__item').find((item) => item.text().includes('指标与评分证据'))?.trigger('click')
    await nextTick()
    expect(wrapper.text()).toContain('6.8354%')
    expect(wrapper.text()).toContain('94.30%')
    expect(wrapper.text()).toContain('23.5750')
    expect(wrapper.text()).toContain('27.85%')
    expect(wrapper.text()).toContain('只解释 SCORE 评分')

    await wrapper.findAll('.el-tabs__item').find((item) => item.text().includes('候选与排除原因'))?.trigger('click')
    await nextTick()
    expect(wrapper.text()).toContain('plannedQty=0，无法委托')
    expect(wrapper.text()).toContain('目标金额 9,500.00 元小于一手 100 股所需 29,131.00 元')

    await wrapper.findAll('.el-tabs__item').find((item) => item.text().includes('数量计算与约束'))?.trigger('click')
    await nextTick()
    expect(wrapper.text()).toContain('plannedQty=floor(targetAmount/(referencePrice×lotSize))×lotSize')
    expect(wrapper.text()).toContain('qty DOWN to lot')
    wrapper.unmount()
  })
})
