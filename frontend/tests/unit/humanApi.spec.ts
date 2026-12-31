import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getHumanDecisionBrief, getHumanGlossary, getHumanInFlightDetail, getHumanInFlightPage, getHumanPostTrade } from '@/api/human'
import { request } from '@/api/http'
import { glossaryLabel } from '@/utils/humanGlossary'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

function section() {
  return { title: '中文标题', headline: '中文结论', primaryMetrics: [], metrics: [], warnings: [] }
}

describe('人类评价 API 运行时契约', () => {
  beforeEach(() => requestMock.mockReset())

  it('事前简报保留中文理由与反馈仅观察语义，原始字段只留在技术详情', async () => {
    requestMock.mockResolvedValue({
      asOfDate: '2026-12-28', title: '医药行业买入决策', statusText: '已确认', conclusionText: '六只形成计划',
      reasons: [{ text: '趋势位于前列', metricLabel: '趋势强度', displayValue: '前 2%' }], risks: [{ level: 'high', levelText: '高', text: '证据不足' }],
      actionText: '查看后续执行', confidence: { label: '证据不足', sampleCount: 20 },
      feedbackUse: { state: 'OBSERVED_ONLY', stateText: '仅观察，未用于本次买入判断', reason: '样本不足' },
      reviewSummary: { label: '尚未形成复盘' }, evidence: [{ id: 'EV-1', label: '规则依据', summary: '中文摘要' }],
      technicalDetails: { decisionId: 'QD-RAW', ruleId: 'QR-RAW' },
    })
    const result = await getHumanDecisionBrief('QD-1', '600285')
    expect(result.reasons[0]?.metricLabel).toBe('趋势强度')
    expect(result.feedbackUse?.state).toBe('OBSERVED_ONLY')
    expect(result.feedbackUse?.stateText).toContain('未用于')
    expect(result.technicalDetails.ruleId).toBe('QR-RAW')
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/human/decisions/QD-1/brief', method: 'GET', params: { focusCode: '600285' } })
  })

  it('事中列表使用真实分页并保留历史日期与详情原始关联', async () => {
    requestMock.mockResolvedValueOnce({
      asOfDate: '2026-12-18', requestedAsOfDate: '2026-12-18', title: '持仓处置', conclusionText: '中文总结',
      summary: { groupCount: 14, itemCount: 78, heldQty: 32500, availableQty: 32000, sellItemCount: 13, needActionCount: 1, watchCount: 0, doneCount: 77 },
      page: 2, size: 10, total: 14, totalPages: 2,
      items: [{ title: '银行处置', statusText: '需要处理', conclusionText: '中文', asOfDate: '2026-12-18', detailRef: '/quant/human/in-flight/QD-1?asOfDate=2026-12-18', summary: { itemCount: 10, heldQty: 100, availableQty: 50, sellItemCount: 1, needActionCount: 1, watchCount: 0, doneCount: 9 }, warnings: [], technicalDetails: { parentDecisionId: 'QD-1' } }], warnings: [],
    }).mockResolvedValueOnce({
      asOfDate: '2026-12-18', title: '银行处置', statusText: '需要处理', conclusionText: '中文', summary: { itemCount: 1, heldQty: 300, availableQty: 250, sellItemCount: 1, needActionCount: 1, watchCount: 0, doneCount: 0 },
      items: [{ name: '平安银行', stockCode: '000001', holdingText: '持有300股，可卖250股', actionText: '没有下一根分钟行情', statusText: '未成交', reasonText: '没有行情', resultText: '没有成交', reviewText: '尚未复盘', reviewed: false, evidence: [], technicalDetails: { rawOutcome: 'UNFILLED_NO_NEXT_BAR' } }], warnings: [], evidence: [], technicalDetails: {},
    })
    const page = await getHumanInFlightPage({ accountId: 'SIM-QTEST-01', asOfDate: '2026-12-18', page: 2, size: 10 })
    expect(page.totalPages).toBe(2)
    expect(page.summary.availableQty).toBe(32000)
    expect(page.items[0]?.technicalDetails.parentDecisionId).toBe('QD-1')
    const detail = await getHumanInFlightDetail('QD-1', { accountId: 'SIM-QTEST-01', asOfDate: '2026-12-18' })
    expect(detail.items[0]?.holdingText).toContain('可卖250股')
    expect(detail.items[0]?.technicalDetails.rawOutcome).toBe('UNFILLED_NO_NEXT_BAR')
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/quant/human/in-flight/QD-1', method: 'GET', params: { accountId: 'SIM-QTEST-01', asOfDate: '2026-12-18' } })
  })

  it('事后评价直接保留后端中文数值，无法判断的滑点不被改成零', async () => {
    requestMock.mockResolvedValue({
      accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29', asOfDate: '2026-12-29', title: '交易评价', headline: '中文总结',
      performance: { ...section(), sampleText: '21 个交易日', dataQualityText: '现金一致' },
      attribution: { ...section(), sectors: [{ name: '现金', weightContribution: '-0.79%', selectionContribution: '0%', interactionContribution: '0%', totalContribution: '-0.79%', averagePortfolioWeight: '93.3%', averageBenchmarkWeight: '0%' }], benchmarkText: '内部政策基准' },
      execution: { ...section(), policySummaries: [{ label: '历史盘中回补成交', orderCount: 137, filledOrderCount: 137, cancelledOrderCount: 0, orderFillRate: '100%', quantityFillRate: '100%', feeAmount: '739.76 元', slippageText: '无法判断（没有独立成交基准）' }] },
      experience: { title: '经验', headline: '证据不足', statusText: '证据不足', usableForDecision: false, details: [{ label: '近20日复盘胜率', statusText: '证据不足', usableForDecision: false, coverageText: '0.48%' }], warnings: [] },
      warnings: [], evidenceRefs: [], technicalDetails: { sourceStandards: ['EVAL_STD_V2'] },
    })
    const result = await getHumanPostTrade({ accountId: 'SIM-QTEST-01', fromDate: '2026-12-01', toDate: '2026-12-29' })
    expect(result.accountId).toBe('SIM-QTEST-01')
    expect(result.execution.policySummaries[0]?.slippageText).toContain('无法判断')
    expect(result.execution.policySummaries[0]?.slippageText).not.toContain('0.00')
    expect(result.attribution.sectors[0]?.name).toBe('现金')
    expect(result.experience.usableForDecision).toBe(false)
    expect(result.summaryNarrative).toBeUndefined()
  })

  it('事后评价保留 summaryNarrative 的章节、正文与 bullets', async () => {
    requestMock.mockResolvedValue({
      accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29', asOfDate: '2026-12-29', title: '交易评价', headline: '短摘要',
      summaryNarrative: {
        title: '阶段交易评价·完整总结', asOfDate: '2026-12-29', accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29',
        coverage: '240 个交易日；6 节', sectionCount: 6,
        sections: [
          { key: 'scope', title: '一、评价范围与数据质量', text: '评价范围正文', bullets: ['账户：SIM-QTEST-03', '样本交易日：240 个交易日'] },
          { key: 'performance', title: '二、这段时间表现', text: '表现正文', bullets: ['时间加权收益：-43.7509%'] },
        ],
      },
      performance: { ...section(), sampleText: '240 个交易日', dataQualityText: '现金一致' },
      attribution: { ...section(), sectors: [], benchmarkText: 'IT服务100%等权' },
      execution: { ...section(), policySummaries: [] },
      experience: { title: '经验', headline: '证据不足', statusText: '证据不足', usableForDecision: false, details: [], warnings: [] },
      warnings: [], evidenceRefs: [], technicalDetails: {},
    })
    const result = await getHumanPostTrade({ accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29' })
    expect(result.summaryNarrative?.title).toBe('阶段交易评价·完整总结')
    expect(result.summaryNarrative?.coverage).toContain('240 个交易日')
    expect(result.summaryNarrative?.sectionCount).toBe(6)
    expect(result.summaryNarrative?.sections[0]?.bullets).toEqual(['账户：SIM-QTEST-03', '样本交易日：240 个交易日'])
  })

  it('术语字典按后端 label 翻译，未知代码不直接暴露', async () => {
    requestMock.mockResolvedValue({ version: 'HUMAN_VIEW_BOOK_V1', metrics: [{ code: 'ROC20', label: '20日动量', description: '中文', unit: '百分比' }], statuses: [{ code: 'CONFIRMED', label: '已确认', description: '中文', unit: '状态' }] })
    const glossary = await getHumanGlossary()
    expect(glossaryLabel(glossary, 'metrics', 'ROC20')).toBe('20日动量')
    expect(glossaryLabel(glossary, 'metrics', 'UNKNOWN_RAW')).toBe('未提供中文说明')
    expect(glossaryLabel(glossary, 'statuses', 'CONFIRMED')).toBe('已确认')
  })
})
