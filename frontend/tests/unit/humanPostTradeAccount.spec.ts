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
import type { TradeAccount } from '@/api/trade'
import type { HumanPostTrade } from '@/api/human'
import HumanPostTradeView from '@/views/quant/HumanPostTradeView.vue'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const accountsMock = vi.mocked(getTradeAccounts)
const postTradeMock = vi.mocked(getHumanPostTrade)
const freshAccounts: TradeAccount[] = [
  { accountId: 'SIM-001', name: '量化基本投资主账户', initialCash: '100000000', cashTotal: null, cashAvailable: null },
  { accountId: 'SIM-QTEST-03', name: '量化AI账户二', initialCash: '100000', cashTotal: '100000', cashAvailable: '100000' },
]
const staleAccounts: TradeAccount[] = [
  { accountId: 'SIM-QTEST-06', name: '量化AI-第二轮', initialCash: '100000', cashTotal: '100000', cashAvailable: '100000' },
  { accountId: 'SIM-QTEST-01', name: '量化对照-AI', initialCash: '2000000', cashTotal: null, cashAvailable: null },
]

function mountView(): { wrapper: any; store: ReturnType<typeof useTradeAccountStore> } {
  const pinia = createPinia()
  setActivePinia(pinia)
  const store = useTradeAccountStore()
  // Reproduce the old cached list/selection left in the Pinia store before the account rename.
  store.accounts = staleAccounts
  store.selectedAccountId = 'SIM-QTEST-06'
  const wrapper = mount(HumanPostTradeView, {
    global: {
      plugins: [ElementPlus, pinia],
      stubs: { DataState: true, HumanEvaluationJourney: true, PostTradeDetailDrawer: true, RouterLink: true },
    },
  })
  return { wrapper, store }
}

beforeEach(() => {
  accountsMock.mockReset()
  postTradeMock.mockReset()
  accountsMock.mockResolvedValue(freshAccounts)
  postTradeMock.mockResolvedValue({ accountId: 'SIM-QTEST-03' } as HumanPostTrade)
  routeState.query = { accountId: 'SIM-QTEST-06', fromDate: '2026-01-05', toDate: '2026-11-30' }
})

describe('阶段交易评价账户刷新', () => {
  it('强制刷新已缓存的账户列表，并把旧链接 SIM-QTEST-06 映射到 SIM-QTEST-03', async () => {
    const { wrapper, store } = mountView()
    await flushPromises()
    expect(accountsMock).toHaveBeenCalledTimes(1)
    expect(store.accounts.map((account) => account.accountId)).toEqual(['SIM-001', 'SIM-QTEST-03'])
    expect(store.accounts.find((account) => account.accountId === 'SIM-QTEST-03')?.name).toBe('量化AI账户二')
    expect(store.selectedAccountId).toBe('SIM-QTEST-03')
    expect(postTradeMock).toHaveBeenCalledWith({ accountId: 'SIM-QTEST-03', fromDate: '2026-01-05', toDate: '2026-11-30' })
    expect(postTradeMock).not.toHaveBeenCalledWith(expect.objectContaining({ accountId: 'SIM-QTEST-06' }))
    expect(wrapper.text()).toContain('量化AI账户二')
    wrapper.unmount()
  })

  it('旧 query 不存在的账户时回退到已有账户，并可在选择后提交 SIM-QTEST-03', async () => {
    routeState.query = { accountId: 'SIM-QTEST-99', fromDate: '2026-01-05', toDate: '2026-11-30' }
    const { wrapper, store } = mountView()
    await flushPromises()
    expect(postTradeMock).toHaveBeenLastCalledWith(expect.objectContaining({ accountId: 'SIM-001' }))
    expect(store.selectedAccountId).toBe('SIM-001')
    wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'SIM-QTEST-03')
    await flushPromises()
    await wrapper.find('form').trigger('submit')
    await flushPromises()
    expect(postTradeMock).toHaveBeenLastCalledWith(expect.objectContaining({ accountId: 'SIM-QTEST-03' }))
    wrapper.unmount()
  })
})
