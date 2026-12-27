import type { DecisionEvidence } from '@/api/decision360'
import type { QuantDecision } from '@/api/quant'
import { expectRecord } from '@/api/runtime'

export type ArchiveFileKind = 'rule' | 'run' | 'decision' | 'order' | 'fill'

export interface ArchiveFile {
  id: string
  kind: ArchiveFileKind
  title: string
  subtitle: string
  status: string
  date: string
  summary: string
  payload: unknown
}

export interface ArchiveColumn {
  id: ArchiveFileKind
  label: string
  english: string
  code: string
  files: ArchiveFile[]
}

export interface ArchiveField {
  label: string
  value: string
}

export function buildDecisionArchive(decisions: QuantDecision[], evidence: DecisionEvidence | undefined): ArchiveColumn[] {
  const fills = evidence?.orders.flatMap((order) => order.fills.map((fill) => ({ ...fill, name: fill.name || order.name }))) ?? []
  return [
    {
      id: 'rule', label: '规则', english: 'RULE BLUEPRINT', code: '01',
      files: evidence ? [{ id: evidence.rule.ruleId, kind: 'rule', title: evidence.rule.ruleName, subtitle: `${evidence.rule.ruleType} / v${evidence.rule.version}`, status: evidence.rule.status, date: evidence.rule.updatedAt, summary: evidence.rule.description, payload: evidence.rule }] : [],
    },
    {
      id: 'run', label: '运行', english: 'RUN SNAPSHOT', code: '02',
      files: evidence ? [{ id: evidence.run.run.runId, kind: 'run', title: evidence.run.run.tradeDate, subtitle: `${evidence.run.run.universeSize} UNIVERSE / ${evidence.run.run.hitCount} HIT`, status: evidence.run.run.status, date: evidence.run.run.createdAt, summary: `${evidence.run.run.ruleId} · RULE v${evidence.run.run.ruleVersion}`, payload: evidence.run.run }] : [],
    },
    {
      id: 'decision', label: '决策', english: 'DECISION', code: '03',
      files: decisions.map((decision) => {
        const selected = evidence?.detail.decision.decisionId === decision.decisionId ? evidence.detail : undefined
        return {
          id: decision.decisionId, kind: 'decision', title: decision.decisionDate, subtitle: decision.accountId,
          status: decision.status, date: decision.updatedAt, summary: `${decision.ruleId} / v${decision.ruleVersion}`,
          payload: selected ? { ...decision, decisionItems: selected.items.length, reviewId: selected.review?.reviewId ?? '', reviewNetPnl: selected.review?.netPnl ?? '' } : decision,
        }
      }),
    },
    {
      id: 'order', label: '委托', english: 'ORDERS', code: '04',
      files: (evidence?.orders ?? []).map((order) => ({ id: order.orderId, kind: 'order', title: `${order.name} ${order.code}`, subtitle: `${order.side} / ${order.qty ?? '--'} / ${order.status}`, status: order.status, date: order.tradeDate, summary: order.rejectReason || `${order.executionPolicy || 'LEGACY'} · ${order.strategy}`, payload: order })),
    },
    {
      id: 'fill', label: '成交', english: 'FILLS', code: '05',
      files: fills.map((fill) => ({ id: fill.fillId, kind: 'fill', title: `${fill.name} ${fill.code}`, subtitle: `${fill.side} / ${fill.qty ?? '--'} / ${fill.price ?? '--'}`, status: 'BOOKED', date: fill.tradeDate, summary: `${fill.voucherNo || 'NO VOUCHER'} · ${fill.entryId || 'NO ENTRY'}`, payload: fill })),
    },
  ]
}

export function visibleArchiveWindow<T>(files: T[], selectedIndex: number, size = 6): T[] {
  if (files.length <= size) return files
  const safeIndex = Math.max(0, Math.min(selectedIndex, files.length - 1))
  const start = Math.max(0, Math.min(safeIndex - Math.floor(size / 2), files.length - size))
  return files.slice(start, start + size)
}

export function archiveFileFields(file: ArchiveFile): ArchiveField[] {
  const record = expectRecord(file.payload, '档案记录')
  return Object.entries(record).flatMap(([label, raw]) => {
    if (raw === null || raw === undefined || raw === '') return [{ label, value: '--' }]
    if (['string', 'number', 'boolean'].includes(typeof raw)) return [{ label, value: String(raw) }]
    if (Array.isArray(raw)) return [{ label, value: `${raw.length} records` }]
    return [{ label, value: JSON.stringify(raw) }]
  })
}

export function archiveFileRoute(file: ArchiveFile): string {
  if (file.kind === 'decision') return `/quant/decisions/${encodeURIComponent(file.id)}`
  if (file.kind === 'rule') return `/quant/research/rules?ruleId=${encodeURIComponent(file.id)}`
  if (file.kind === 'run') {
    const run = expectRecord(file.payload, '运行档案')
    return `/quant/research/runs?ruleId=${encodeURIComponent(String(run.ruleId ?? ''))}&runId=${encodeURIComponent(file.id)}`
  }
  return ''
}
