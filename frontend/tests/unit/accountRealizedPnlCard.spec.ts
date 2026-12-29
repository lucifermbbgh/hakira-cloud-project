import ElementPlus from 'element-plus'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import AccountRealizedPnlCard from '@/components/trade/AccountRealizedPnlCard.vue'

const rows = [
  { tradeDate: '2026-12-01', realizedGross: '1741.23', fees: '1457.12', netPnl: '284.11' },
  { tradeDate: '2026-12-24', realizedGross: '98.00', fees: '194.79', netPnl: '-96.79' },
]

describe('账户已实现盈亏卡片', () => {
  it('用 Decimal 汇总净盈亏、费用和毛盈亏，并区分查询区间与记录日期', () => {
    const wrapper = mount(AccountRealizedPnlCard, { props: { accountId: 'SIM-QTEST-01', rows, fromDate: '2026-12-01', toDate: '2026-12-29' }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('187.32')
    expect(wrapper.text()).toContain('1,651.91')
    expect(wrapper.text()).toContain('1,839.23')
    expect(wrapper.text()).toContain('2026-12-01 至 2026-12-29')
    expect(wrapper.text()).toContain('实际记录：2026-12-01 至 2026-12-24')
    expect(wrapper.text()).toContain('与“复盘样本统计”是不同口径，不相加')
  })

  it('没有记录时使用空态而不是伪造零盈亏', () => {
    const wrapper = mount(AccountRealizedPnlCard, { props: { rows: [] }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('没有已实现盈亏记录')
    expect(wrapper.find('.realized-pnl-grid').exists()).toBe(false)
  })
})
