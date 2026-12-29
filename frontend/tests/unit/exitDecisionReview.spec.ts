import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getExitDecision, getExitDecisionPage } from '@/api/quant'
import type { ExitDecisionDetail } from '@/api/quant'
import ExitDecisionReview from '@/components/quant/ExitDecisionReview.vue'

vi.mock('@/api/quant', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/quant')>()
  return { ...actual, getExitDecisionPage: vi.fn(), getExitDecision: vi.fn() }
})
const listMock = vi.mocked(getExitDecisionPage)
const detailMock = vi.mocked(getExitDecision)

const detail: ExitDecisionDetail = {
  decision: { exitDecisionId: 'EXD-1', parentDecisionId: 'QD-1', decisionType: 'SELL', source: 'EXIT_POLICY', decisionDate: '2026-12-02', dataCutoff: '2026-12-02T09:30:00', accountId: 'SIM-QTEST-01', status: 'CONFIRMED', policyJson: '{"takeProfitNetPct":0.005}', parentRuleId: 'QR-1', parentRuleVersion: 1, note: '', createdAt: '', createdBy: 'admin', updatedAt: '' },
  items: [
    { code: '000538', name: '云南白药', heldQty: 100, availableQty: 100, buyAmount: 5389.05, buyFees: 0, avgCost: 53.8905, observedPrice: 54.35, sellAmount: 5435, sellFees: 7.77, netReturn: 0.007084, action: 'SELL', exitReason: 'TAKE_PROFIT_NET', detail: { explain: '开盘实际成本净收益 0.71% 命中止盈阈值', nextCheck: 'INTRADAY_STOP_TAKE_OR_TIME_EXIT' } },
    { code: '000423', name: '东阿阿胶', heldQty: 100, availableQty: 100, buyAmount: 5085.05, buyFees: 0, avgCost: 50.8505, observedPrice: 50.57, sellAmount: 5057, sellFees: 7.58, netReturn: -0.007007, action: 'HOLD', exitReason: 'NO_TRIGGER_AT_OPEN', detail: { explain: '开盘未触发，等待盘中或收盘', nextCheck: 'INTRADAY_STOP_TAKE_OR_TIME_EXIT' } },
  ],
  parentDecision: { decisionId: 'QD-1', decisionDate: '2026-11-30', ruleId: 'QR-1', ruleVersion: 1, runId: '', accountId: 'SIM-QTEST-01', totalBudget: 100000, maxItems: 10, status: 'CONFIRMED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '' },
  execution: { linked: true, orders: [{ orderId: 'ORD-1', decisionId: 'QD-1', side: 'SELL', status: 'FILLED' }], fills: [{ fillId: 'FILL-1', orderId: 'ORD-1', side: 'SELL', tradeTime: '2026-12-02T09:30:00' }] },
}

describe('独立 SELL 决策档案', () => {
  beforeEach(() => { listMock.mockReset(); detailMock.mockReset(); listMock.mockResolvedValue({ items: [detail.decision], total: null, page: 1, size: 1, limited: true }); detailMock.mockResolvedValue(detail) })
  it('区分止盈、等待复核和实际执行', async () => {
    const wrapper = mount(ExitDecisionReview, { props: { canManage: true, initialExitDecisionId: 'EXD-1' }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    await flushPromises()
    expect(wrapper.text()).toContain('费后止盈')
    expect(wrapper.text()).toContain('等待复核')
    expect(wrapper.text()).toContain('不是最终持有结论')
    expect(wrapper.text()).toContain('不是委托成交状态')
    expect(wrapper.text()).toContain('实际执行证据')
    expect(wrapper.text()).toContain('盘中止损/止盈或时间退出复核')
    await wrapper.findAll('.el-tabs__item').find((item) => item.text() === '委托与成交')?.trigger('click')
    expect(wrapper.text()).toContain('ORD-1')
    expect(wrapper.text()).toContain('FILL-1')
    expect(wrapper.text()).toContain('父 BUY decisionId')
    wrapper.unmount()
  })
})
