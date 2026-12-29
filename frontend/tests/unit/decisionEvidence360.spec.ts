import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getQuantDecision360 } from '@/api/quant'
import type { Decision360 } from '@/api/quant'
import DecisionEvidence360 from '@/components/quant/DecisionEvidence360.vue'

vi.mock('@/api/quant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/quant')>()
  return { ...actual, getQuantDecision360: vi.fn() }
})
const get360Mock = vi.mocked(getQuantDecision360)

function sample(): Decision360 {
  return {
    generatedAt: '2026-12-28T16:40:00+08:00', decisionId: 'QD-LEGACY', legacy: true, formalEligible: false,
    precheck: {
      state: 'LEGACY_READ_ONLY', canReview: false, canCancel: false, primaryBlocker: null,
      blockers: [], warnings: [{ code: 'LEGACY_SNAPSHOT_MISSING', message: '未冻结输入快照' }],
      counts: { plannedQty: 1800, linkedOrderCount: 0, linkedFillCount: 0, buyQty: 0, sellQty: 0, openQty: 0, reviewCount: 1, reviewAuditCount: 0 },
      executionWindow: { decisionDate: '2026-12-18', nextTradingDate: '2026-12-21', today: '2026-12-28', passed: true }, reviewCount: 1, reviewAuditCount: 0,
    },
    decisionDoc: { completeness: { frozen: false, memoFrozen: false }, memo: null, snapshot: null },
    execution: { linked: false, orders: [], fills: [], vouchers: [], voucherGaps: [], auditLog: [] },
    timeline: [{ at: '2026-12-23T22:50:38+08:00', type: 'CREATED', title: '决策创建', actor: 'admin' }],
    missing: [{ field: 'snapshot', reason: 'LEGACY_UNFROZEN' }, { field: 'memo', reason: 'NOT_RECORDED' }],
    legacyCompat: { isLegacy: true, snapshotMissing: true, strategyMatchedOrderCount: 13, strategyMatchedOrderIds: [], notice: '旧数据 strategy 命中仅供历史查阅。' },
  }
}

describe('Decision 360 证据展示', () => {
  beforeEach(() => get360Mock.mockReset())

  it('按后端 primaryBlocker 选择主阻塞，而不是固定取第一条', async () => {
    const data = sample()
    data.precheck.primaryBlocker = 'SECOND_BLOCKER'
    data.precheck.blockers = [
      { code: 'FIRST_BLOCKER', message: '次要阻塞' },
      { code: 'SECOND_BLOCKER', message: '主要阻塞', nextStep: '先处理主阻塞' },
    ]
    get360Mock.mockResolvedValue(data)
    const wrapper = mount(DecisionEvidence360, { props: { decisionId: 'QD-LEGACY' }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    await nextTick()
    expect(wrapper.text()).toContain('主要阻塞')
    expect(wrapper.text()).toContain('先处理主阻塞')
    expect(wrapper.text()).not.toContain('次要阻塞')
    expect(wrapper.text()).toContain('历史 strategy 命中 13 笔')
    expect(wrapper.text()).toContain('不计入显式执行证据')
    expect(wrapper.text()).toContain('历史只读')
    wrapper.unmount()
  })

  it('缺失集合为空时显示空态而不是 undefined', async () => {
    const data = sample()
    data.missing = []
    data.timeline = []
    get360Mock.mockResolvedValue(data)
    const wrapper = mount(DecisionEvidence360, { props: { decisionId: 'QD-LEGACY' }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    await nextTick()
    expect(wrapper.text()).toContain('无')
    expect(wrapper.text()).not.toContain('undefined')
    wrapper.unmount()
  })
})
