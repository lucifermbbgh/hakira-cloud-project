import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getHumanDecisionBrief, getHumanInFlightDetail } from '@/api/human'
import type { HumanDecisionBrief, HumanInFlightDetail, HumanPostTrade } from '@/api/human'
import DecisionBriefPanel from '@/components/human/DecisionBriefPanel.vue'
import InFlightDetailDrawer from '@/components/human/InFlightDetailDrawer.vue'
import PostTradeDetailDrawer from '@/components/human/PostTradeDetailDrawer.vue'
import type { QuantDecisionItem } from '@/api/quant'

vi.mock('@/api/human', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/human')>()
  return { ...actual, getHumanDecisionBrief: vi.fn(), getHumanInFlightDetail: vi.fn() }
})
const briefMock = vi.mocked(getHumanDecisionBrief)
const inFlightMock = vi.mocked(getHumanInFlightDetail)

const brief: HumanDecisionBrief = {
  asOfDate: '2026-12-28', title: '2026-12-28 · 医药行业 · 买入决策', focusStockName: '羚锐制药', statusText: '已确认', conclusionText: '六只形成买入计划',
  reasons: [{ text: '趋势位于行业前列', metricLabel: '趋势强度', contributionText: '29.4 / 30 分' }], risks: [{ level: 'high', levelText: '高', text: '反馈经验不足' }],
  actionText: '查看后续委托', confidence: { label: '证据不足', sampleText: '20 条样本', explanation: '不代表收益保证' },
  feedbackUse: { state: 'OBSERVED_ONLY', stateText: '仅观察，未用于本次买入判断', reason: '前瞻样本不足' },
  reviewSummary: { label: '尚未形成复盘', text: '不使用其他决策收益替代' }, evidence: [{ id: 'EV-1', label: '规则依据', summary: '中文摘要' }],
  technicalDetails: { decisionId: 'QD-RAW', ruleId: 'QR-RAW', metricCode: 'ROC20' },
}
const items: QuantDecisionItem[] = [{ rankNo: 1, code: '600285', name: '羚锐制药', triggered: true, targetWeight: 0.1, plannedQty: 100, referencePrice: 20, estimatedAmount: 2000 }]
const detail: HumanInFlightDetail = {
  title: '2026-12-29 · 银行行业 · 持仓处置', statusText: '需要处理', conclusionText: '一项需要关注', asOfDate: '2026-12-29', detailRef: '',
  summary: { itemCount: 1, heldQty: 300, availableQty: 250, sellItemCount: 1, holdItemCount: 0, needActionCount: 1, watchCount: 0, doneCount: 0 },
  items: [{ name: '平安银行', stockCode: '000001', holdingText: '持有 300 股，可卖 250 股', actionText: '没有下一根分钟行情', statusText: '未成交', reasonText: '没有下一根行情，不能假设成交', resultText: '本次回放没有成交', reviewText: '尚未复盘', reviewed: false, evidence: [], technicalDetails: { rawOutcome: 'UNFILLED_NO_NEXT_BAR' } }],
  warnings: [{ text: '开盘快照不代表收盘持仓', whatToDo: '查看下一交易日' }], evidence: [], technicalDetails: { parentDecisionId: 'QD-RAW' },
}
function postSection() {
  return { title: '中文问题', headline: '中文回答', primaryMetrics: [], metrics: [], warnings: [{ source: '执行质量', text: '没有独立基准', whatToDo: '不要当成零滑点' }] }
}
const post: HumanPostTrade = {
  accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29', asOfDate: '2026-12-29', title: '阶段评价', headline: '中文总结',
  performance: { ...postSection(), sampleText: '21 个交易日' }, attribution: { ...postSection(), sectors: [] },
  execution: { ...postSection(), policySummaries: [{ label: '历史盘中回补成交', orderCount: 1, filledOrderCount: 1, cancelledOrderCount: 0, orderFillRate: '100%', quantityFillRate: '100%', feeAmount: '1.00 元', slippageText: '无法判断（没有独立成交基准）' }] },
  experience: { title: '经验', headline: '证据不足', statusText: '证据不足', usableForDecision: false, details: [], warnings: [] },
  warnings: [], evidenceRefs: [], technicalDetails: { sourceStandards: ['EVAL_STD_V2'] },
}

describe('人类评价组件', () => {
  beforeEach(() => { briefMock.mockReset(); inFlightMock.mockReset() })

  it('事前默认显示中文判断，原始编号只在展开技术详情后出现', async () => {
    briefMock.mockResolvedValue(brief)
    const wrapper = mount(DecisionBriefPanel, { props: { decisionId: 'QD-RAW', items }, global: { plugins: [ElementPlus] }, attachTo: document.body })
    await flushPromises()
    expect(wrapper.text()).toContain('仅观察，未用于本次买入判断')
    expect(wrapper.text()).toContain('趋势强度')
    expect(wrapper.text()).not.toContain('OBSERVED_ONLY')
    expect(wrapper.find('.brief-technical pre').isVisible()).toBe(false)
    await wrapper.find('.brief-technical .el-collapse-item__header').trigger('click')
    await flushPromises()
    expect(wrapper.find('.brief-technical pre').isVisible()).toBe(true)
    expect(wrapper.find('.brief-technical pre').text()).toContain('QR-RAW')
    wrapper.unmount()
  })

  it('事中逐股区分可卖数量、未成交原因与尚未复盘，不把原始结果码当说明', async () => {
    inFlightMock.mockResolvedValue(detail)
    const wrapper = mount(InFlightDetailDrawer, { props: { modelValue: true, parentDecisionId: 'QD-RAW', accountId: 'SIM-QTEST-01', asOfDate: '2026-12-29' }, global: { plugins: [ElementPlus] }, attachTo: document.body })
    await flushPromises()
    expect(wrapper.text()).toContain('持有 300 股，可卖 250 股')
    expect(wrapper.text()).toContain('没有下一根行情，不能假设成交')
    expect(wrapper.text()).toContain('尚未复盘')
    expect(wrapper.find('.el-table__body').text()).not.toContain('UNFILLED_NO_NEXT_BAR')
    expect(inFlightMock).toHaveBeenCalledWith('QD-RAW', { accountId: 'SIM-QTEST-01', asOfDate: '2026-12-29' })
    wrapper.unmount()
  })

  it('事后执行抽屉保留无法判断和中文下一步，不显示内部标准', async () => {
    const wrapper = mount(PostTradeDetailDrawer, { props: { modelValue: true, data: post, section: 'execution' }, global: { plugins: [ElementPlus], stubs: { RouterLink: { template: '<a><slot /></a>' } } }, attachTo: document.body })
    await flushPromises()
    expect(wrapper.text()).toContain('无法判断（没有独立成交基准）')
    expect(wrapper.text()).toContain('不要当成零滑点')
    expect(wrapper.findAll('.posttrade-detail__section').map((node) => node.text()).join('')).not.toContain('EVAL_STD_V2')
    expect(wrapper.find('.el-drawer__body pre').isVisible()).toBe(false)
    wrapper.unmount()
  })
})
