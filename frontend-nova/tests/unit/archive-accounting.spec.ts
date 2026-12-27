import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { request } from '@/api/http'
import { archiveDirectory } from '@/archive/directory'
import accountingModules from '@/archive/domains/accounting'

vi.mock('@/api/http', () => ({ request: vi.fn() }))

interface RequestConfig {
  url?: string
  method?: string
  data?: { page?: number; size?: number; [key: string]: unknown }
  params?: Record<string, unknown>
}

const entrySummaries = [
  { entryId: 'ENTRY-1', voucherNo: '记-2026-001', entryDate: '2026-12-18', description: '收到客户货款', totalDebit: 1200, totalCredit: 1200, status: 'POSTED', entries: [] },
  { entryId: 'ENTRY-2', voucherNo: '记-2026-002', entryDate: '2026-12-19', description: '支付办公费用', totalDebit: 300, totalCredit: 300, status: 'PENDING', entries: [] },
]

function responseFor(config: RequestConfig): unknown {
  const { url, method } = config
  if (url === '/entry/search' && method === 'POST') {
    const page = config.data?.page ?? 1
    return { items: page === 1 ? entrySummaries : [entrySummaries[1]], total: 21, page, size: config.data?.size ?? 10 }
  }
  if (url === '/entry/ENTRY-1') return { ...entrySummaries[0], entries: [
    { accountCode: '1002', accountName: '银行存款', description: '客户回款', debitAmount: 1200, creditAmount: 0, aux: [] },
    { accountCode: '1122', accountName: '应收账款', description: '核销应收', debitAmount: 0, creditAmount: 1200, aux: [] },
  ] }
  if (url === '/entry/ENTRY-2') return { ...entrySummaries[1], entries: [
    { accountCode: '6602', accountName: '管理费用', description: '办公用品', debitAmount: 300, creditAmount: 0, aux: [] },
    { accountCode: '1001', accountName: '库存现金', description: '现金支付', debitAmount: 0, creditAmount: 300, aux: [] },
  ] }
  if (url === '/subject/list') return [{ subjectCode: '1002', subjectName: '银行存款', category: '资产', balanceDirection: 'DEBIT' }]
  if (url === '/report/ledger') return [{ subjectCode: '1002', subjectName: '银行存款', openingDebit: 500, openingCredit: 0, periodDebit: 1200, periodCredit: 300, closingDebit: 1400, closingCredit: 0, entries: [{ voucherNo: '记-2026-001', entryDate: '2026-12-18', description: '收到客户货款', debitAmount: 1200, creditAmount: 0 }] }]
  if (url === '/report/detail-ledger' || url === '/report/journal') return [{ voucherNo: '记-2026-001', entryDate: '2026-12-18', description: '收到客户货款', debitAmount: 1200, creditAmount: 0 }]
  if (url === '/report/balance-sheet') return { period: '202612', assets: [{ subjectCode: '1002', subjectName: '银行存款', amount: 1400 }], liabilities: [{ subjectCode: '2202', subjectName: '应付账款', amount: 200 }], equity: [{ subjectCode: '4001', subjectName: '实收资本', amount: 1200 }], totalAssets: 1400, totalLiabilities: 200, totalEquity: 1200, balanced: true }
  if (url === '/report/income-statement') return { period: '202612', operatingRevenue: 5000, operatingCost: 2000, operatingProfit: 3000, totalProfit: 3000, incomeTax: 300, netProfit: 2700 }
  if (url === '/report/cash-flow') return { period: '202612', operatingInflow: 5000, operatingOutflow: 2000, operatingNet: 3000, investingNet: -200, financingNet: 100, netIncrease: 2900 }
  if (url === '/report/render/coverage') return { templateId: 'quant-cas-v1', reportType: 'income-statement', period: '202612', sheet: '利润表', totalLines: 2, mappedLines: 1, zeroFilledLines: 0, renderedLines: 1, unmappedLines: 1, lines: [{ lineCode: 'REVENUE', lineName: '营业收入', mapped: true, zeroFilled: false, value: 5000 }, { lineCode: 'OTHER', lineName: '其他项目', mapped: false, zeroFilled: false, value: null }] }
  if (url === '/report/export/logs') return { items: [{ id: 'LOG-1', reportType: 'income-statement', period: '202612', format: 'XLSX', templateId: 'quant-cas-v1', operator: '财务管理员', status: 'SUCCESS', ip: '127.0.0.1', createdAt: '2026-12-26T10:00:00' }], total: 1, page: 1, size: 10 }
  if (url === '/budget/query/page' || url === '/budget/variance/page') return { period: '202612', items: [{ subjectCode: '6602', subjectName: '管理费用', budgetAmount: 1000, actualAmount: 1200, variance: 200, overBudget: true }], total: 1, page: 1, size: 10, totalBudget: 1000, totalActual: 1200, totalVariance: 200 }
  if (url === '/task/reconciliation/runs') return [{ runId: 'RUN-1', startTime: '2026-12-26T10:00:00', endTime: '2026-12-26T10:00:02', ruleCount: 2, hitCount: 1, status: 'DONE' }, { runId: 'RUN-2', startTime: '2026-12-25T10:00:00', endTime: '2026-12-25T10:00:02', ruleCount: 2, hitCount: 0, status: 'SUCCESS' }]
  if (url === '/task/reconciliation/results') return [{ ruleCode: 'BALANCE', ruleName: config.params?.runId === 'RUN-2' ? '凭证与库存一致性' : '凭证借贷平衡', status: config.params?.runId === 'RUN-2' ? 'PASS' : 'FAIL', hitCount: config.params?.runId === 'RUN-2' ? 0 : 1, detail: '核对凭证借贷金额及关联业务记录', createdAt: '2026-12-26T10:00:02' }]
  throw new Error(`Unexpected request: ${method} ${url}`)
}

function budgetResponse(subjectCode: string, subjectName: string): unknown {
  return {
    period: '202612', page: 1, size: 10, total: 1,
    totalBudget: 1000, totalActual: 1200, totalVariance: 200,
    items: [{ subjectCode, subjectName, budgetAmount: 1000, actualAmount: 1200, variance: 200, overBudget: true }],
  }
}

function mountModule(id: keyof typeof accountingModules) {
  const entry = archiveDirectory.find((item) => item.id === id)
  expect(entry).toBeDefined()
  return mount(accountingModules[id]!, { props: { entry } })
}

function callsFor(url: string) {
  return vi.mocked(request).mock.calls.map(([config]) => config as RequestConfig).filter((config) => config.url === url)
}

interface DeferredRequest {
  promise: Promise<unknown>
  resolve: (value: unknown) => void
  reject: (reason: Error) => void
}

function deferredRequest(): DeferredRequest {
  let resolve!: (value: unknown) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<unknown>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}

function useDeferredRequests(deferred: Record<string, DeferredRequest>): void {
  vi.mocked(request).mockImplementation(((config: RequestConfig) => {
    const key = config.url === '/task/reconciliation/results'
      ? `${config.url}/${String(config.params?.runId ?? '')}`
      : config.url ?? ''
    return deferred[key]?.promise ?? Promise.resolve(responseFor(config))
  }) as typeof request)
}

beforeEach(() => {
  vi.mocked(request).mockReset()
  vi.mocked(request).mockImplementation(((config: RequestConfig) => Promise.resolve(responseFor(config))) as typeof request)
})

describe('Archive OS accounting domain', () => {
  it('registers exactly the seven accounting archive modules', () => {
    expect(Object.keys(accountingModules).sort()).toEqual([
      'accounting-budget', 'accounting-delivery', 'accounting-ledger', 'accounting-reconciliation',
      'accounting-reports', 'accounting-voucher-detail', 'accounting-vouchers',
    ])
  })

  it('reads vouchers with real server pagination and human-readable records', async () => {
    const wrapper = mountModule('accounting-vouchers')
    await flushPromises()
    expect(wrapper.get('[data-testid="archive-domain-module"]').attributes('data-module-id')).toBe('accounting-vouchers')
    expect(wrapper.text()).toContain('记-2026-001')
    expect(wrapper.text()).toContain('收到客户货款')
    expect(wrapper.text()).toContain('1,200.00')
    expect(callsFor('/entry/search')[0]).toMatchObject({ method: 'POST', data: { page: 1, size: 10 } })
    await wrapper.get('.accounting-pagination > div button:last-child').trigger('click')
    await flushPromises()
    expect(callsFor('/entry/search')[1]).toMatchObject({ data: { page: 2, size: 10 } })
    expect(callsFor('/entry/search').every((config) => config.method === 'POST')).toBe(true)
  })

  it('loads the first real voucher detail and switches complete entry lines', async () => {
    const wrapper = mountModule('accounting-voucher-detail')
    await flushPromises()
    expect(callsFor('/entry/ENTRY-1')).toHaveLength(1)
    expect(wrapper.get('h1').text()).toContain('记-2026-001 · 收到客户货款')
    expect(wrapper.text()).toContain('银行存款')
    expect(wrapper.text()).toContain('应收账款')
    expect(wrapper.text()).toContain('1,200.00')
    await wrapper.findAll('.accounting-selector button')[1]!.trigger('click')
    await flushPromises()
    expect(callsFor('/entry/ENTRY-2')).toHaveLength(1)
    expect(wrapper.get('h1').text()).toContain('记-2026-002 · 支付办公费用')
    expect(wrapper.text()).toContain('管理费用')
  })

  it('reads general, detail and journal ledgers by subject and period', async () => {
    const wrapper = mountModule('accounting-ledger')
    await flushPromises()
    expect(callsFor('/report/ledger')[0]?.params).toEqual({ period: '202612' })
    expect(wrapper.text()).toContain('银行存款')
    await wrapper.findAll('.accounting-tabs button')[1]!.trigger('click')
    await flushPromises()
    expect(callsFor('/report/detail-ledger')[0]?.params).toEqual({ subjectCode: '1002', period: '202612' })
    await wrapper.findAll('.accounting-tabs button')[2]!.trigger('click')
    await flushPromises()
    expect(callsFor('/report/journal')[0]?.params).toEqual({ period: '202612' })
    expect(wrapper.text()).toContain('记-2026-001')
  })

  it('presents all three statements with project names and real amounts', async () => {
    const wrapper = mountModule('accounting-reports')
    await flushPromises()
    expect(callsFor('/report/balance-sheet')).toHaveLength(1)
    expect(callsFor('/report/income-statement')).toHaveLength(1)
    expect(callsFor('/report/cash-flow')).toHaveLength(1)
    expect(wrapper.text()).toContain('资产 = 负债 + 所有者权益')
    await wrapper.findAll('.accounting-tabs button')[1]!.trigger('click')
    expect(wrapper.text()).toContain('四、净利润')
    expect(wrapper.text()).toContain('2,700.00')
    await wrapper.findAll('.accounting-tabs button')[2]!.trigger('click')
    expect(wrapper.text()).toContain('现金及现金等价物净增加额')
    expect(wrapper.text()).toContain('2,900.00')
  })

  it('shows template coverage and export audit logs without export actions', async () => {
    const wrapper = mountModule('accounting-delivery')
    await flushPromises()
    expect(callsFor('/report/render/coverage')[0]?.params).toEqual({ reportType: 'income-statement', period: '202612' })
    expect(callsFor('/report/export/logs')[0]?.params).toEqual({ page: 1, size: 10 })
    expect(wrapper.text()).toContain('营业收入')
    expect(wrapper.text()).toContain('其他项目')
    expect(wrapper.text()).toContain('财务管理员')
    expect(wrapper.text()).not.toContain('导出 XLSX')
  })

  it('uses real budget execution and variance page contracts', async () => {
    const wrapper = mountModule('accounting-budget')
    await flushPromises()
    expect(callsFor('/budget/query/page')[0]?.params).toEqual({ period: '202612', page: 1, size: 10 })
    expect(wrapper.text()).toContain('管理费用')
    expect(wrapper.text()).toContain('+200.00')
    expect(wrapper.text()).toContain('超预算')
    await wrapper.findAll('.accounting-tabs button')[1]!.trigger('click')
    await flushPromises()
    expect(callsFor('/budget/variance/page')[0]?.params).toEqual({ period: '202612', page: 1, size: 10 })
  })

  it('selects reconciliation runs and names Chinese rule results', async () => {
    const wrapper = mountModule('accounting-reconciliation')
    await flushPromises()
    expect(callsFor('/task/reconciliation/results')[0]?.params).toEqual({ runId: 'RUN-1' })
    expect(wrapper.text()).toContain('凭证借贷平衡')
    expect(wrapper.text()).toContain('存在差异')
    await wrapper.findAll('.accounting-selector button')[1]!.trigger('click')
    await flushPromises()
    expect(callsFor('/task/reconciliation/results')[1]?.params).toEqual({ runId: 'RUN-2' })
    expect(wrapper.text()).toContain('凭证与库存一致性')
    expect(wrapper.text()).toContain('通过')
  })
})


describe('Archive OS accounting stale request guards', () => {
  it('keeps voucher B when slower voucher A arrives later', async () => {
    const wrapper = mountModule('accounting-voucher-detail')
    await flushPromises()
    const slowA = deferredRequest()
    const fastB = deferredRequest()
    useDeferredRequests({ '/entry/ENTRY-1': slowA, '/entry/ENTRY-2': fastB })
    const buttons = wrapper.findAll('.accounting-selector button')
    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    fastB.resolve(responseFor({ url: '/entry/ENTRY-2' }))
    await flushPromises()
    expect(wrapper.get('h1').text()).toBe('记-2026-002 · 支付办公费用')
    slowA.resolve(responseFor({ url: '/entry/ENTRY-1' }))
    await flushPromises()
    expect(wrapper.get('h1').text()).toBe('记-2026-002 · 支付办公费用')
    expect(wrapper.text()).toContain('办公用品')
    expect(wrapper.text()).not.toContain('客户回款')
  })

  it('does not let stale voucher A failure clear voucher B loading', async () => {
    const wrapper = mountModule('accounting-voucher-detail')
    await flushPromises()
    const slowA = deferredRequest()
    const currentB = deferredRequest()
    useDeferredRequests({ '/entry/ENTRY-1': slowA, '/entry/ENTRY-2': currentB })
    const buttons = wrapper.findAll('.accounting-selector button')
    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    slowA.reject(new Error('stale voucher A failed'))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(true)
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    currentB.resolve(responseFor({ url: '/entry/ENTRY-2' }))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    expect(wrapper.get('h1').text()).toBe('记-2026-002 · 支付办公费用')
  })

  it('keeps reconciliation run B results when slower run A arrives later', async () => {
    const wrapper = mountModule('accounting-reconciliation')
    await flushPromises()
    const slowA = deferredRequest()
    const fastB = deferredRequest()
    useDeferredRequests({
      '/task/reconciliation/results/RUN-1': slowA,
      '/task/reconciliation/results/RUN-2': fastB,
    })
    const buttons = wrapper.findAll('.accounting-selector button')
    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    fastB.resolve(responseFor({ url: '/task/reconciliation/results', params: { runId: 'RUN-2' } }))
    await flushPromises()
    expect(wrapper.text()).toContain('凭证与库存一致性')
    slowA.resolve(responseFor({ url: '/task/reconciliation/results', params: { runId: 'RUN-1' } }))
    await flushPromises()
    expect(wrapper.text()).toContain('凭证与库存一致性')
    expect(wrapper.text()).not.toContain('凭证借贷平衡')
    expect(wrapper.text()).toContain('RUN-2')
  })

  it('does not let stale run A failure clear run B result loading', async () => {
    const wrapper = mountModule('accounting-reconciliation')
    await flushPromises()
    const slowA = deferredRequest()
    const currentB = deferredRequest()
    useDeferredRequests({
      '/task/reconciliation/results/RUN-1': slowA,
      '/task/reconciliation/results/RUN-2': currentB,
    })
    const buttons = wrapper.findAll('.accounting-selector button')
    await buttons[0]!.trigger('click')
    await buttons[1]!.trigger('click')
    slowA.reject(new Error('stale run A failed'))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(true)
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    currentB.resolve(responseFor({ url: '/task/reconciliation/results', params: { runId: 'RUN-2' } }))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('凭证与库存一致性')
  })

  it('keeps budget variance B when slower execution A arrives later', async () => {
    const wrapper = mountModule('accounting-budget')
    await flushPromises()
    const slowA = deferredRequest()
    const fastB = deferredRequest()
    useDeferredRequests({ '/budget/query/page': slowA, '/budget/variance/page': fastB })
    const tabs = wrapper.findAll('.accounting-tabs button')
    await tabs[0]!.trigger('click')
    await tabs[1]!.trigger('click')
    fastB.resolve(budgetResponse('6601', '销售费用'))
    await flushPromises()
    expect(wrapper.text()).toContain('销售费用')
    slowA.resolve(budgetResponse('6602', '管理费用'))
    await flushPromises()
    expect(wrapper.text()).toContain('销售费用')
    expect(wrapper.text()).not.toContain('管理费用')
    expect(tabs[1]!.attributes('aria-selected')).toBe('true')
  })

  it('does not let stale execution A failure clear variance B loading', async () => {
    const wrapper = mountModule('accounting-budget')
    await flushPromises()
    const slowA = deferredRequest()
    const currentB = deferredRequest()
    useDeferredRequests({ '/budget/query/page': slowA, '/budget/variance/page': currentB })
    const tabs = wrapper.findAll('.accounting-tabs button')
    await tabs[0]!.trigger('click')
    await tabs[1]!.trigger('click')
    slowA.reject(new Error('stale execution A failed'))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(true)
    expect(wrapper.find('[role="alert"]').exists()).toBe(false)
    currentB.resolve(budgetResponse('6601', '销售费用'))
    await flushPromises()
    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('销售费用')
  })
})
