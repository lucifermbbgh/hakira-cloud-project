import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import { archiveDirectory, filterArchiveDirectory, originalArchiveRouteCount } from '@/archive/directory'
import { buildDecisionCards, executionReason, isExecutionException, isPendingDecision, sideLabel } from '@/archive/decisionArchive'
import type { PortfolioSummary } from '@/api/portfolio'
import type { QuantDecision, QuantRule } from '@/api/quant'
import type { TradeOrder } from '@/api/trade'
import ArchiveTaskCard from '@/components/archive/ArchiveTaskCard.vue'
import { ArchiveDataState, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'

const decisions: QuantDecision[] = [
  { decisionId: 'QD-20261223225038781576', decisionDate: '2026-12-18', source: 'RULE', ruleId: 'QR-1', ruleVersion: 1, runId: 'RUN-1', accountId: 'SIM-1', totalBudget: 100000, maxItems: 10, status: 'CLOSED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '2026-12-23' },
  { decisionId: 'QD-20261223224905901357', decisionDate: '2026-12-22', source: 'RULE', ruleId: 'QR-MISSING', ruleVersion: 1, runId: 'RUN-2', accountId: 'SIM-2', totalBudget: 80000, maxItems: 8, status: 'CONFIRMED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '2026-12-24' },
]

const rules = [
  { ruleId: 'QR-1', ruleName: '医药质量成长精选', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'MED', description: '', status: 'ACTIVE', version: 1, createdBy: '', createdAt: '', updatedAt: '', items: [] },
] as QuantRule[]

const portfolios = [
  { portfolioId: 'PF-1', name: '稳健成长组合', accountId: 'SIM-1', accountName: '模拟投资一户', status: 'ACTIVE', description: '', itemCount: 3 },
] as PortfolioSummary[]

describe('Archive OS directory and registry', () => {
  it('keeps all 32 original capabilities on Archive module routes with two workspaces', () => {
    const modules = archiveDirectory.filter((entry) => entry.kind === 'module')
    const workspaces = archiveDirectory.filter((entry) => entry.kind === 'workspace')
    expect(originalArchiveRouteCount).toBe(32)
    expect(archiveDirectory).toHaveLength(34)
    expect(modules).toHaveLength(32)
    expect(modules.every((entry) => entry.route === `/archive/module/${entry.id}`)).toBe(true)
    expect(workspaces.map((entry) => entry.route)).toEqual(['/archive', '/archive/decisions'])
    expect(new Set(archiveDirectory.map((entry) => entry.id)).size).toBe(archiveDirectory.length)
  })

  it('routes all four quant capabilities through the unified module registry', () => {
    const quantEntries = archiveDirectory.filter((entry) => entry.domain === 'quant')
    expect(quantEntries).toHaveLength(4)
    expect(quantEntries.every((entry) => entry.kind === 'module' && entry.route.startsWith('/archive/module/'))).toBe(true)
  })

  it('searches Chinese names, English names and real source paths', () => {
    expect(filterArchiveDirectory('凭证').some((entry) => entry.id === 'accounting-vouchers')).toBe(true)
    expect(filterArchiveDirectory('CHAIN PROOF').some((entry) => entry.id === 'audit-chain')).toBe(true)
    expect(filterArchiveDirectory('/trade/orders').map((entry) => entry.id)).toContain('trade-orders')
    expect(filterArchiveDirectory('not-a-real-module')).toEqual([])
  })
})

describe('Archive human-first records', () => {
  it('uses rule names, dates and account names instead of decision IDs as card titles', () => {
    const cards = buildDecisionCards(decisions, rules, portfolios)
    expect(cards[0]?.title).toBe('医药质量成长精选 · 2026-12-18')
    expect(cards[0]?.accountName).toBe('模拟投资一户')
    expect(cards[0]?.title).not.toContain(decisions[0]!.decisionId)
    expect(cards[1]?.title).toBe('未命名规则 · 2026-12-22')
    expect(cards[1]?.title).not.toContain('QR-MISSING')
    expect(isPendingDecision(decisions[0]!)).toBe(false)
    expect(isPendingDecision(decisions[1]!)).toBe(true)
  })

  it('labels MANUAL decisions without inventing a rule name', () => {
    const manual: QuantDecision = { ...decisions[1]!, decisionId: 'QD-MANUAL', source: 'MANUAL', ruleId: null, ruleVersion: null, runId: null, maxItems: null }
    const [card] = buildDecisionCards([manual], rules, portfolios)
    expect(card?.title).toBe('手工决策 · 2026-12-22')
    expect(card?.ruleName).toBe('手工决策')
  })

  it('describes execution with human direction and reason', () => {
    const order = { status: 'PARTIALLY_FILLED', qty: '200', filledQty: '100', remainingQty: '100', rejectReason: '' } as TradeOrder
    expect(isExecutionException(order)).toBe(true)
    expect(sideLabel('BUY')).toBe('买入')
    expect(sideLabel('SELL')).toBe('卖出')
    expect(executionReason(order)).toContain('已成交 100 / 200 股')
  })

  it('keeps the technical ID secondary and copyable on work cards', () => {
    const id = decisions[0]!.decisionId
    const wrapper = mount(ArchiveTaskCard, {
      props: { title: '医药质量成长精选 · 2026-12-18', eyebrow: 'DECISION', status: 'CLOSED', technicalId: id, technicalLabel: '决策 ID' },
      global: { stubs: { 'router-link': true } },
    })
    expect(wrapper.get('[data-testid="archive-card-title"]').text()).toBe('医药质量成长精选 · 2026-12-18')
    expect(wrapper.get('[data-testid="archive-card-title"]').text()).not.toMatch(/^(QD|ORD|FILL|RUN)-/)
    expect(wrapper.get('.archive-technical-id code').text()).toBe(id)
    expect(wrapper.get('button[aria-label="复制决策 ID"]').isVisible()).toBe(true)
  })
})

describe('Archive shared UI', () => {
  it('exposes loading, error and empty states with retry', async () => {
    const loading = mount(ArchiveDataState, { props: { loading: true } })
    expect(loading.get('[role="status"]').text()).toContain('正在读取真实数据')
    const error = mount(ArchiveDataState, { props: { error: 'gateway unavailable' } })
    await error.get('button').trigger('click')
    expect(error.emitted('retry')).toHaveLength(1)
    const empty = mount(ArchiveDataState, { props: { empty: true, emptyText: '今天无需行动' } })
    expect(empty.get('[data-testid="archive-empty-state"]').text()).toContain('今天无需行动')
  })

  it('renders semantic statuses in Chinese while retaining the raw status', () => {
    const wrapper = mount(ArchiveStatus, { props: { status: 'PARTIALLY_FILLED' } })
    expect(wrapper.text()).toBe('部分成交')
    expect(wrapper.attributes('title')).toBe('PARTIALLY_FILLED')
    expect(wrapper.classes()).toContain('archive-status--warning')
  })

  it('formats dynamic record columns and supports row click and expansion', async () => {
    const rows = [{ id: 'ROW-1', name: '浦发银行', qty: 100, amount: 1000 }]
    const wrapper = mount(ArchiveRecordTable, {
      props: {
        rows,
        rowKey: 'id',
        expandable: true,
        columns: [
          { key: 'name', label: '标的' },
          { key: 'qty', label: '数量', value: (row: typeof rows[number]) => `${row.qty} 股` },
          { key: 'amount', label: '金额', value: (row: typeof rows[number]) => `¥ ${row.amount.toFixed(2)}` },
        ],
      },
      slots: { detail: '<span class="test-detail">成交明细</span>' },
    })
    expect(wrapper.text()).toContain('浦发银行')
    expect(wrapper.text()).toContain('100 股')
    expect(wrapper.text()).toContain('¥ 1000.00')
    await wrapper.get('.archive-record-table__row').trigger('click')
    expect(wrapper.emitted('rowClick')?.[0]?.[0]).toEqual(rows[0])
    await wrapper.get('button[aria-label="展开或收起记录详情"]').trigger('click')
    expect(wrapper.get('.test-detail').text()).toBe('成交明细')
  })
})
