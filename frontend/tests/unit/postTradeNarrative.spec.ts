import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import type { HumanPostSummaryNarrative } from '@/api/human'
import PostTradeNarrative from '@/components/human/PostTradeNarrative.vue'

const narrative: HumanPostSummaryNarrative = {
  title: '阶段交易评价·完整总结',
  asOfDate: '2026-12-29',
  accountId: 'SIM-QTEST-03',
  fromDate: '2026-01-05',
  toDate: '2026-12-29',
  coverage: '账户 SIM-QTEST-03；评价区间 2026-01-05 至 2026-12-29；240 个交易日；覆盖六节。',
  sectionCount: 6,
  sections: [
    { key: 'scope', title: '一、评价范围与数据质量', text: '评价范围正文', bullets: ['期末权益：56,249.14 元', '成交笔数：4355 笔'] },
    { key: 'performance', title: '二、这段时间表现', text: '组合表现正文', bullets: ['时间加权收益：-43.7509%', '最大回撤：49.283%'] },
    { key: 'attribution', title: '三、钱从哪里来', text: '归因正文', bullets: ['行业配置贡献：2.43%', '选股贡献：-14.97%'] },
    { key: 'execution', title: '四、执行质量', text: '执行正文', bullets: ['成单率：95.11%', '交易费用：25,773.21 元'] },
    { key: 'experience', title: '五、哪些交易经验可用', text: '经验正文', bullets: ['近20日复盘胜率：样本达标；用于下一笔买入：否'] },
    { key: 'warnings', title: '六、口径提醒与限制', text: '提醒正文', bullets: ['归因基准是内部政策参考，不是官方指数或可交易产品。'] },
  ],
}

function mountNarrative(narrativeValue: HumanPostSummaryNarrative | undefined) {
  return mount(PostTradeNarrative, { props: { narrative: narrativeValue }, global: { plugins: [ElementPlus] } })
}

describe('阶段交易评价结构化总结', () => {
  it('默认展开呈现六节正文和 bullets，并可收起/再次展开', async () => {
    const wrapper = mountNarrative(narrative)
    expect(wrapper.find('[data-testid="posttrade-summary-narrative"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('阶段交易评价·完整总结')
    expect(wrapper.text()).toContain('覆盖六节')
    expect(wrapper.findAll('.posttrade-narrative__section')).toHaveLength(6)
    expect(wrapper.findAll('.posttrade-narrative__bullets li')).toHaveLength(10)
    expect(wrapper.find('[data-testid="posttrade-narrative-attribution"]').text()).toContain('选股贡献：-14.97%')
    const body = wrapper.find('[data-testid="posttrade-narrative-body"]')
    // v-show default state: mounted, not display:none. jsdom's isVisible is not reliable for unsized elements.
    expect(body.attributes('style') ?? '').not.toContain('display: none')
    await wrapper.find('.posttrade-narrative__toggle').trigger('click')
    await nextTick()
    expect(body.attributes('style')).toContain('display: none')
    expect(wrapper.find('.posttrade-narrative__toggle').text()).toContain('展开全文')
    await wrapper.find('.posttrade-narrative__toggle').trigger('click')
    await nextTick()
    expect(body.attributes('style') ?? '').not.toContain('display: none')
    wrapper.unmount()
  })

  it('旧接口没有 summaryNarrative 时不渲染且不报错', () => {
    const wrapper = mountNarrative(undefined)
    expect(wrapper.find('[data-testid="posttrade-summary-narrative"]').exists()).toBe(false)
    expect(wrapper.text()).toBe('')
    wrapper.unmount()
  })
})
