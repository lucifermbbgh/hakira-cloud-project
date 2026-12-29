import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it } from 'vitest'

import type { TradeAccountOverview } from '@/api/trade'
import AccountCashOverview from '@/components/trade/AccountCashOverview.vue'

const account: TradeAccountOverview = { accountId: 'SIM-QTEST-01', initialCash: '100000', cash: '32621.72', cashAvailable: '32621.72', positionCost: '67264', marketValue: '67264', unrealizedPnl: '0', totalEquity: '99885.72', positionCount: 21 }

describe('账户资金概览', () => {
  it('按账户显示可用现金、总权益和持仓上下文', () => {
    const wrapper = mount(AccountCashOverview, { props: { account }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('可用现金')
    expect(wrapper.text()).toContain('32,621.72')
    expect(wrapper.text()).toContain('99,885.72')
    expect(wrapper.text()).toContain('67,264.00')
    expect(wrapper.text()).toContain('持仓标的数 21')
    expect(wrapper.text()).toContain('SIM-QTEST-01')
  })

  it('现金为 0 时显示 0.00 而不是空态', () => {
    const wrapper = mount(AccountCashOverview, { props: { account: { ...account, cashAvailable: '0', positionCount: 0 } }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('0.00')
    expect(wrapper.text()).toContain('持仓标的数 0')
  })
})
