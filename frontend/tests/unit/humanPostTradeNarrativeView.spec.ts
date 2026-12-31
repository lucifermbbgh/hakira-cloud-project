import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const routeState = vi.hoisted(() => ({ query: {} as Record<string, string> }))
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return { ...actual, useRoute: () => ({ query: routeState.query }) }
})
vi.mock('@/api/trade', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/trade')>()
  return { ...actual, getTradeAccounts: vi.fn() }
})
vi.mock('@/api/human', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/human')>()
  return { ...actual, getHumanPostTrade: vi.fn() }
})

import { getHumanPostTrade } from '@/api/human'
import { getTradeAccounts } from '@/api/trade'
import HumanPostTradeView from '@/views/quant/HumanPostTradeView.vue'

const accountsMock = vi.mocked(getTradeAccounts)
const postTradeMock = vi.mocked(getHumanPostTrade)
const section = { title: '标题', headline: '总结', primaryMetrics: [], metrics: [], warnings: [] }
const narrative = {
  title: '阶段交易评价·完整总结',
  asOfDate: '2026-12-29', accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29',
  coverage: '账户 SIM-QTEST-03；240 个交易日；覆盖六节。', sectionCount: 6,
  sections: [
    { key: 'scope', title: '一、评价范围与数据质量', text: '评价范围正文', bullets: ['期初权益：100,000.00 元'] },
    { key: 'performance', title: '二、这段时间表现', text: '组合表现正文', bullets: ['时间加权收益：-43.7509%'] },
    { key: 'attribution', title: '三、钱从哪里来', text: '归因正文', bullets: ['选股贡献：-14.97%'] },
    { key: 'execution', title: '四、执行质量', text: '执行正文', bullets: ['成单率：95.11%'] },
    { key: 'experience', title: '五、哪些交易经验可用', text: '经验正文', bullets: ['用于下一笔买入：否'] },
    { key: 'warnings', title: '六、口径提醒与限制', text: '提醒正文', bullets: ['基准是内部政策参考'] },
  ],
}
const DataStateStub = {
  props: ['loading', 'error', 'empty'],
  template: '<div v-if="!loading && !error && !empty"><slot /></div>',
}

beforeEach(() => {
  accountsMock.mockReset(); postTradeMock.mockReset()
  accountsMock.mockResolvedValue([{ accountId: 'SIM-QTEST-03', name: '量化AI账户二', initialCash: '100000', cashTotal: '100000', cashAvailable: '100000' }])
  postTradeMock.mockResolvedValue({
    accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29', asOfDate: '2026-12-29', title: '这段时间的交易评价', headline: '短摘要',
    summaryNarrative: narrative,
    performance: { ...section, sampleText: '240 个交易日', dataQualityText: '现金一致' },
    attribution: { ...section, sectors: [], benchmarkText: 'IT服务100%等权' },
    execution: { ...section, policySummaries: [] },
    experience: { title: '经验', headline: '证据不足', statusText: '证据不足', usableForDecision: false, details: [], warnings: [] },
    warnings: [], evidenceRefs: [], technicalDetails: {},
  } as any)
  routeState.query = { accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-12-29' }
})

describe('阶段交易评价页完整总结接线', () => {
  it('在 hero 下方渲染接口 summaryNarrative 的全部六节和 bullets', async () => {
    setActivePinia(createPinia())
    const wrapper = mount(HumanPostTradeView, { global: { plugins: [ElementPlus], stubs: { DataState: DataStateStub, HumanEvaluationJourney: true, PostTradeDetailDrawer: true, RouterLink: true } } })
    await flushPromises()
    expect(wrapper.find('[data-testid="posttrade-summary-narrative"]').exists()).toBe(true)
    expect(wrapper.findAll('.posttrade-narrative__section')).toHaveLength(6)
    expect(wrapper.findAll('.posttrade-narrative__bullets li')).toHaveLength(6)
    expect(wrapper.text()).toContain('阶段交易评价·完整总结')
    expect(wrapper.find('[data-testid="posttrade-narrative-attribution"]').text()).toContain('选股贡献：-14.97%')
    expect(wrapper.find('[data-testid="posttrade-summary-narrative"]').attributes('data-testid')).toBe('posttrade-summary-narrative')
    // Narrative must appear above the four cards, but below the hero.
    const html = wrapper.html()
    expect(html.indexOf('posttrade-summary-narrative')).toBeGreaterThan(html.indexOf('posttrade-hero'))
    expect(html.indexOf('posttrade-summary-narrative')).toBeLessThan(html.indexOf('posttrade-grid'))
    wrapper.unmount()
  })
})
