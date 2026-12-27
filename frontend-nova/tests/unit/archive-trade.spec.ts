import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { archiveDirectory } from '@/archive/directory'
import tradeModules from '@/archive/domains/trade'
import { getTradeOrders } from '@/archive/domains/trade/api'
import PortfoliosModule from '@/archive/domains/trade/components/PortfoliosModule.vue'
import RecordsWorkspace from '@/archive/domains/trade/components/RecordsWorkspace.vue'
import StrategyDetailModule from '@/archive/domains/trade/components/StrategyDetailModule.vue'
import { decisionText, fillHeadline, orderAmount, orderHeadline } from '@/archive/domains/trade/format'
import type { TradeFill, TradeOrder } from '@/archive/domains/trade/model'

const { requestMock } = vi.hoisted(() => ({ requestMock: vi.fn() }))
vi.mock('@/api/http', () => ({ request: requestMock }))

const moduleIds = [
  'trade-dashboard', 'trade-positions', 'trade-reconcile', 'trade-fills', 'trade-orders',
  'trade-market', 'trade-strategies', 'trade-strategy-detail', 'trade-portfolios', 'trade-operations',
]

const account = { accountId: 'SIM-ACCOUNT-000000000001', name: '稳健模拟账户', initialCash: '200000', cashTotal: '180000', cashAvailable: '160000' }
const position = { accountId: account.accountId, code: '600000', name: '浦发银行', quantity: '1000', qtyAvailable: '800', costPrice: '9.8', costAmount: '9800', marketValue: '10200', unrealizedPnl: '400' }
const order = {
  orderId: 'ORDER-20261220-000000000000000001', accountId: account.accountId, code: '600000', name: '浦发银行', side: 'BUY',
  orderType: 'LIMIT', price: '10.20', qty: '1000', filledQty: '1000', filledAmount: '10200', avgFillPrice: '10.20', remainingQty: '0',
  status: 'FILLED', tradeDate: '2026-12-20', tif: 'DAY', source: 'ARCHIVE_TEST', strategy: 'ETF 动量轮动', portfolioId: 'PF-1',
  executionPolicy: 'NEXT_OPEN', signalDate: '2026-12-19', createdBy: 'admin', rejectReason: '', createTime: '2026-12-20T01:30:00Z', updatedAt: '2026-12-20T01:30:00Z',
}
const fill = {
  fillId: 'FILL-20261220-000000000000000001', orderId: order.orderId, accountId: account.accountId, code: '600000', name: '浦发银行',
  side: 'BUY', price: '10.20', qty: '1000', amount: '10200', commission: '5', stampDuty: '0', transferFee: '0.2', costBasis: '10205.2',
  tradeDate: '2026-12-20', tradeTime: '09:30:00', entryId: 'ENTRY-000000000001', voucherNo: 'PZ-20261220-001',
}
const run = {
  runId: 'STRATEGY-RUN-000000000000000001', strategy: 'etf_momentum', label: 'ETF 动量轮动', mode: 'BACKTEST',
  windowStart: '2026-01-01', windowEnd: '2026-12-20', tradingDays: 240, benchmarkCode: '000300', initialCash: '200000', finalEquity: '218000',
  totalReturn: .09, annualizedReturn: .095, benchmarkReturn: .05, excessReturn: .04, maxDrawdown: .08, sharpe: 1.2, calmar: 1.1,
  exposure: .7, turnover: 1.2, feesTotal: '120', fills: 1, closedTrades: 1, winRate: .6, profitFactor: 1.5, latestSignal: { side: 'BUY', qty: 1000 },
  createdAt: '2026-12-20T02:00:00Z', params: { lookback: 20 }, summary: {},
}

function fakeRequest({ url }: { url: string; method?: string; params?: Record<string, unknown> }): Promise<unknown> {
  if (url === '/trade/accounts') return Promise.resolve([account])
  if (url === '/trade/account') return Promise.resolve({ ...account, cash: '180000', positionCost: '9800', marketValue: '10200', totalEquity: '190200', positionCount: 1 })
  if (url === '/trade/positions') return Promise.resolve([position])
  if (url === '/trade/reconcile') return Promise.resolve({ accountId: account.accountId, cashAccount: '180000', cashLedger: '180000', diffCash: '0', positionCost: '9800', costLedger: '9800', diffCost: '0', realizedPnl: '400', pnlLedger: '400', diffPnl: '0', positions: [position] })
  if (url === '/trade/pnl/daily') return Promise.resolve([{ tradeDate: '2026-12-20', realizedGross: '500', fees: '100', netPnl: '400' }])
  if (url === '/trade/orders') return Promise.resolve({ items: [order], total: 1, page: 1, size: 12 })
  if (url === '/trade/fills') return Promise.resolve({ items: [fill], total: 1, page: 1, size: 12 })
  if (url === '/market/instruments') return Promise.resolve({ items: [{ code: '600000', name: '浦发银行', market: 'SSE', board: '主板', assetType: 'STOCK', listDate: '1999-11-10', lotSize: 100, tickSize: .01, priceLimitPct: 10, status: 'ACTIVE', tPlus: 1 }], total: 1, page: 1, size: 8 })
  if (url === '/market/bars/daily') return Promise.resolve({ code: '600000', name: '浦发银行', adjust: 'qfq', items: [{ tradeDate: '2026-12-20', open: 10, high: 10.4, low: 9.9, close: 10.2, preClose: 10, volume: 100000, amount: 1020000, turnoverRate: .2, tradeStatus: 'NORMAL' }] })
  if (url === '/trade/strategy/runs') return Promise.resolve([run])
  if (url === `/trade/strategy/runs/${run.runId}`) return Promise.resolve(run)
  if (url === `/trade/strategy/runs/${run.runId}/equity`) return Promise.resolve([{ date: '2026-12-20', equity: '218000', cash: '20000', strategyNav: 1.09, benchmarkNav: 1.05, benchmarkClose: '4000', exposure: .7 }])
  if (url === `/trade/strategy/runs/${run.runId}/fills`) return Promise.resolve([{ ...fill, name: '', time: '09:30:00', totalFee: '5.2' }])
  if (url === `/trade/strategy/runs/${run.runId}/decisions`) return Promise.resolve([{ date: '2026-12-20', event: 'BUY', detail: { code: '600000', side: 'BUY', qty: 1000 } }])
  if (url === '/trade/portfolio') return Promise.resolve([{ portfolioId: 'PF-000000000001', name: '核心稳健组合', accountId: account.accountId, accountName: account.name, status: 'ACTIVE', description: '真实核心组合', itemCount: 1 }])
  if (url === '/trade/risk/alerts') return Promise.resolve([])
  if (url === '/trade/ops/overview') return Promise.resolve({ generatedAt: '2026-12-20T02:00:00Z', ordersByStatus: { FILLED: 1 }, orderTotal: 1, fills: 1, lastFillDate: '2026-12-20', accounts: 1, strategyRuns: 1, openRiskAlerts: 0, recentOps: [] })
  if (url === '/trade/ops/logs') return Promise.resolve([{ id: 'OPS-00000000000001', occurredAt: '2026-12-20T02:00:00Z', operator: 'admin', action: 'ORDER_CREATED', entityType: 'ORDER', entityId: order.orderId, detail: '创建浦发银行买入委托' }])
  return Promise.reject(new Error(`未模拟的真实接口：${url}`))
}

beforeEach(() => {
  requestMock.mockReset()
  requestMock.mockImplementation(fakeRequest)
})

describe('Archive OS 交易执行域', () => {
  it('精确注册 10 个模块，每个模块都渲染带身份的真实 Archive 根节点且只发 GET', async () => {
    expect(Object.keys(tradeModules)).toEqual(moduleIds)
    for (const id of moduleIds) {
      const entry = archiveDirectory.find((item) => item.id === id)
      expect(entry).toBeDefined()
      const wrapper = mount(tradeModules[id]!, { props: { entry } })
      await flushPromises()
      await flushPromises()
      const root = wrapper.find('[data-testid="archive-domain-module"]')
      expect(root.exists(), id).toBe(true)
      expect(root.attributes('data-module-id')).toBe(id)
      expect(wrapper.text()).not.toContain('[object Object]')
      wrapper.unmount()
    }
    expect(requestMock).toHaveBeenCalled()
    expect(requestMock.mock.calls.every(([config]) => config.method === 'GET')).toBe(true)
  })

  it('委托主标题使用标的、方向、数量、状态和金额，长 ID 不进入主标题', () => {
    const headline = orderHeadline(order as TradeOrder)
    expect(headline).toContain('浦发银行')
    expect(headline).toContain('买入 1,000')
    expect(headline).toContain('已成交')
    expect(headline).toContain('¥10,200.00')
    expect(headline).not.toContain(order.orderId)
  })

  it('取消限价委托按 price × qty 显示 450，主卡与详情不混用累计成交金额', async () => {
    const cancelled = { ...order, status: 'CANCELLED', price: '4.5', qty: '100', filledQty: '0', filledAmount: '0', avgFillPrice: null }
    expect(orderAmount(cancelled)).toBe('450.00')
    expect(orderHeadline(cancelled)).toContain('已取消 · ¥450.00')

    requestMock.mockResolvedValueOnce({ items: [cancelled], total: 1, page: 1, size: 12 })
    const entry = archiveDirectory.find((item) => item.id === 'trade-orders')!
    const wrapper = mount(RecordsWorkspace, { props: { entry } })
    await flushPromises()
    expect(wrapper.text()).toContain('浦发银行 · 买入 100 · 已取消 · ¥450.00')
    await wrapper.find('button[aria-label="展开或收起记录详情"]').trigger('click')
    expect(wrapper.text()).toContain('委托金额')
    expect(wrapper.text()).toContain('累计成交金额')
    expect(wrapper.text()).toContain('¥450.00')
    expect(wrapper.text()).toContain('¥0.00')
    wrapper.unmount()
  })

  it('未成交的累计成交金额 0 不覆盖委托金额，市价无价格时不虚构金额', () => {
    const unfilled = { ...order, status: 'NEW', price: '4.5', qty: '100', filledQty: '0', filledAmount: '0' }
    expect(orderAmount(unfilled)).toBe('450.00')
    expect(orderAmount(unfilled)).not.toBe(unfilled.filledAmount)
    expect(orderAmount({ ...unfilled, orderType: 'MARKET', price: null })).toBeNull()
  })

  it('成交主标题使用标的、方向、数量×价格和时间，长 ID 不进入主标题', () => {
    const headline = fillHeadline(fill as TradeFill)
    expect(headline).toContain('浦发银行')
    expect(headline).toContain('买入 1,000 × ¥10.20')
    expect(headline).toContain('2026-12-20 09:30:00')
    expect(headline).not.toContain(fill.fillId)
    expect(headline).not.toContain(fill.orderId)
  })

  it('保留委托真实服务端分页参数和总数', async () => {
    requestMock.mockResolvedValueOnce({ items: [order], total: 27, page: 2, size: 5 })
    const result = await getTradeOrders({ page: 2, size: 5, code: '600000' })
    expect(result).toMatchObject({ total: 27, page: 2, size: 5 })
    expect(result.items).toHaveLength(1)
    expect(requestMock).toHaveBeenCalledWith({ url: '/trade/orders', method: 'GET', params: { page: 2, size: 5, code: '600000' } })
  })

  it('风控仅提供 OPEN/ACKED，ACKED 真实查询失败后仍保留筛选表单并可重试', async () => {
    const entry = archiveDirectory.find((item) => item.id === 'trade-portfolios')!
    const wrapper = mount(PortfoliosModule, { props: { entry } })
    await flushPromises()
    const form = wrapper.find('form.risk-filters')
    const statusSelect = form.findAll('select')[1]!
    const options = statusSelect.findAll('option')
    expect(options.map((option) => option.attributes('value'))).toEqual(['', 'OPEN', 'ACKED'])
    expect(statusSelect.text()).toContain('已确认')
    expect(statusSelect.text()).not.toContain('CLOSED')
    expect(statusSelect.text()).not.toContain('已闭环')

    await statusSelect.setValue('ACKED')
    await form.trigger('submit')
    await flushPromises()
    let riskRequest = requestMock.mock.calls.filter(([config]) => config.url === '/trade/risk/alerts').at(-1)?.[0]
    expect(riskRequest).toMatchObject({ method: 'GET', params: { status: 'ACKED', limit: 100 } })

    requestMock.mockRejectedValueOnce(new Error('筛选服务暂不可用'))
    await statusSelect.setValue('OPEN')
    await form.trigger('submit')
    await flushPromises()
    expect(wrapper.find('form.risk-filters').exists()).toBe(true)
    expect(wrapper.text()).toContain('筛选服务暂不可用')

    await statusSelect.setValue('ACKED')
    await form.trigger('submit')
    await flushPromises()
    riskRequest = requestMock.mock.calls.filter(([config]) => config.url === '/trade/risk/alerts').at(-1)?.[0]
    expect(riskRequest).toMatchObject({ method: 'GET', params: { status: 'ACKED', limit: 100 } })
    expect(wrapper.text()).not.toContain('筛选服务暂不可用')
    expect(wrapper.find('form.risk-filters').exists()).toBe(true)
    wrapper.unmount()
  })

  it('策略详情默认选择第一条真实 run，并读取净值、成交和决策', async () => {
    const entry = archiveDirectory.find((item) => item.id === 'trade-strategy-detail')!
    const wrapper = mount(StrategyDetailModule, { props: { entry } })
    await flushPromises()
    await flushPromises()
    expect(wrapper.find('h1').text()).toBe('ETF 动量轮动')
    expect(wrapper.find('select').element.value).toBe(run.runId)
    expect(wrapper.text()).toContain('策略与基准净值')
    expect(wrapper.text()).toContain('成交明细')
    expect(wrapper.text()).toContain('决策明细')
    expect(wrapper.text()).toContain('浦发银行 · 买入 1,000 × ¥10.20')
    expect(requestMock.mock.calls.some(([config]) => config.url === '/market/instruments' && config.params?.keyword === '600000')).toBe(true)
    const urls = requestMock.mock.calls.map(([config]) => config.url)
    expect(urls).toContain(`/trade/strategy/runs/${run.runId}/equity`)
    expect(urls).toContain(`/trade/strategy/runs/${run.runId}/fills`)
    expect(urls).toContain(`/trade/strategy/runs/${run.runId}/decisions`)
    wrapper.unmount()
  })

  it('将策略决策对象转成可读字段而非原始 JSON', () => {
    const text = decisionText({ date: '2026-12-20', event: 'BUY', detail: { code: '600000', side: 'BUY', qty: 1000 } })
    expect(text).toContain('标的代码：600000')
    expect(text).toContain('方向：买入')
    expect(text).toContain('数量：1000')
    expect(text).not.toContain('{')
  })
})
