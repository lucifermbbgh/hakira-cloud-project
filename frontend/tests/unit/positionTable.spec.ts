import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import PositionTable from '@/components/trade/PositionTable.vue'

const positions = [
  { accountId: 'SIM-1', code: '000001', name: '正持仓', quantity: '100', qtyAvailable: '100', costPrice: '10', costAmount: '1000', marketValue: '1100', unrealizedPnl: '100' },
  { accountId: 'SIM-1', code: '000002', name: '零持仓', quantity: '0', qtyAvailable: '0', costPrice: '0', costAmount: '0', marketValue: '0', unrealizedPnl: '0' },
  { accountId: 'SIM-1', code: '000003', name: '空数量', quantity: null, qtyAvailable: null, costPrice: null, costAmount: null, marketValue: null, unrealizedPnl: null },
]

describe('持仓表格', () => {
  it('只展示数量大于 0 的标的', async () => {
    const wrapper = mount(PositionTable, { props: { positions }, global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(wrapper.text()).toContain('正持仓')
    expect(wrapper.text()).not.toContain('零持仓')
    expect(wrapper.text()).not.toContain('空数量')
    expect(wrapper.findAll('.el-table__body tbody tr')).toHaveLength(1)
  })

  it('全部数量无效时显示持仓空态', () => {
    const wrapper = mount(PositionTable, { props: { positions: positions.slice(1) }, global: { plugins: [ElementPlus] } })
    expect(wrapper.text()).toContain('当前没有持仓')
  })
})
