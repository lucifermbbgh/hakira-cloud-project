import { describe, expect, it } from 'vitest'

import { archiveDirectory, filterArchiveDirectory, originalArchiveRouteCount } from '@/archive/directory'
import { archiveFileRoute, buildDecisionArchive, visibleArchiveWindow } from '@/archive/decisionArchive'
import type { DecisionEvidence } from '@/api/decision360'
import type { QuantDecision } from '@/api/quant'

const decisions: QuantDecision[] = [
  { decisionId: 'QD-CLOSED', decisionDate: '2026-12-18', ruleId: 'QR-1', ruleVersion: 1, runId: 'RUN-1', accountId: 'SIM-1', totalBudget: 100000, maxItems: 10, status: 'CLOSED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '2026-12-23' },
  { decisionId: 'QD-OPEN', decisionDate: '2026-12-22', ruleId: 'QR-1', ruleVersion: 1, runId: 'RUN-2', accountId: 'SIM-2', totalBudget: 100000, maxItems: 10, status: 'CONFIRMED', dataCutoff: '', note: '', exitPolicy: {}, createdAt: '', updatedAt: '2026-12-24' },
]

const evidence = {
  detail: { decision: decisions[0], items: [{ code: '600000' }], review: { reviewId: 'REV-1', netPnl: 74.3 } },
  rule: { ruleId: 'QR-1', ruleName: 'Rule', ruleType: 'SCORE', version: 1, status: 'ACTIVE', updatedAt: '2026-12-23', description: 'real rule' },
  run: { run: { runId: 'RUN-1', ruleId: 'QR-1', ruleVersion: 1, tradeDate: '2026-12-18', universeSize: 79, hitCount: 10, status: 'DONE', createdAt: '2026-12-23' }, results: [] },
  orders: [{ orderId: 'ORD-1', name: '浦发银行', code: '600000', side: 'BUY', qty: '100', status: 'FILLED', tradeDate: '2026-12-21', executionPolicy: 'NEXT_OPEN', strategy: 'QD-CLOSED', fills: [{ fillId: 'FILL-1', name: '浦发银行', code: '600000', side: 'BUY', qty: '100', price: '10', tradeDate: '2026-12-21', voucherNo: 'PZ-1', entryId: 'ENTRY-1' }] }],
} as unknown as DecisionEvidence

describe('Archive OS directory and records', () => {
  it('registers every current original menu capability exactly once', () => {
    expect(originalArchiveRouteCount).toBe(32)
    expect(archiveDirectory).toHaveLength(34)
    expect(new Set(archiveDirectory.map((entry) => entry.id)).size).toBe(archiveDirectory.length)
    expect(archiveDirectory.filter((entry) => entry.migration === 'staged').every((entry) => entry.route.startsWith('/archive/module/'))).toBe(true)
  })

  it('searches Chinese names, English names and real source paths', () => {
    expect(filterArchiveDirectory('凭证').some((entry) => entry.id === 'accounting-vouchers')).toBe(true)
    expect(filterArchiveDirectory('CHAIN PROOF').some((entry) => entry.id === 'audit-chain')).toBe(true)
    expect(filterArchiveDirectory('/trade/orders').map((entry) => entry.id)).toContain('trade-orders')
    expect(filterArchiveDirectory('not-a-real-module')).toEqual([])
  })

  it('builds five real evidence collections without duplicate records', () => {
    const columns = buildDecisionArchive(decisions, evidence)
    expect(columns.map((column) => column.files.length)).toEqual([1, 1, 2, 1, 1])
    const ids = columns.flatMap((column) => column.files.map((file) => file.id))
    expect(new Set(ids).size).toBe(ids.length)
    expect(columns[2]?.files[0]?.payload).toMatchObject({ decisionItems: 1, reviewId: 'REV-1' })
  })

  it('keeps empty execution evidence empty instead of fabricating archive cards', () => {
    const columns = buildDecisionArchive([decisions[1]!], undefined)
    expect(columns[0]?.files).toEqual([])
    expect(columns[3]?.files).toEqual([])
    expect(columns[4]?.files).toEqual([])
    expect(columns[2]?.files).toHaveLength(1)
  })

  it('windows large collections without cloning files', () => {
    const files = Array.from({ length: 13 }, (_, index) => ({ id: `ORD-${index}` }))
    const window = visibleArchiveWindow(files, 8)
    expect(window).toHaveLength(6)
    expect(new Set(window.map((file) => file.id)).size).toBe(6)
    expect(window.some((file) => file.id === 'ORD-8')).toBe(true)
  })

  it('links ready archive records to their existing workbenches', () => {
    const columns = buildDecisionArchive(decisions, evidence)
    expect(archiveFileRoute(columns[2]!.files[0]!)).toBe('/quant/decisions/QD-CLOSED')
    expect(archiveFileRoute(columns[0]!.files[0]!)).toBe('/quant/research/rules?ruleId=QR-1')
    expect(archiveFileRoute(columns[1]!.files[0]!)).toBe('/quant/research/runs?ruleId=QR-1&runId=RUN-1')
    expect(archiveFileRoute(columns[3]!.files[0]!)).toBe('')
  })
})
