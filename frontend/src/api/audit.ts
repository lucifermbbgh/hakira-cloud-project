import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'
import type { components } from '@/api/types/entry'
import type {
  AuditFinding,
  AuditFindingQuery,
  AuditLogQuery,
  AuditRule,
  AuditRun,
  AuditRunResult,
  AuditStats,
  AuditAckStatus,
} from '@/types/audit'

export type AuditTrace = components['schemas']['AuditTraceResponse']
export type AuditLog = components['schemas']['AuditLogResponse']

type AuditLogPageData = components['schemas']['PageResultAuditLogResponse']

function readNumber(record: UnknownRecord, ...keys: string[]): number {
  const value = Number(readField(record, ...keys))
  return Number.isFinite(value) ? value : 0
}

function adaptRun(value: unknown): AuditRun {
  const record = expectRecord(value, '审计跑批')
  return {
    runId: readString(record, 'runId', 'run_id'),
    ruleCount: readNumber(record, 'ruleCount', 'rule_count'),
    hitCount: readNumber(record, 'hitCount', 'hit_count'),
    newCount: readNumber(record, 'newCount', 'new_count'),
    startTime: readString(record, 'startTime', 'start_time'),
    endTime: readString(record, 'endTime', 'end_time'),
    status: readString(record, 'status'),
    errorMsg: readString(record, 'errorMsg', 'error_msg'),
  }
}

function adaptRule(value: unknown): AuditRule {
  const record = expectRecord(value, '审计规则')
  return {
    ruleCode: readString(record, 'ruleCode', 'rule_code'),
    ruleName: readString(record, 'ruleName', 'rule_name'),
    severity: readString(record, 'severity'),
    entityType: readString(record, 'entityType', 'entity_type'),
    enabled: readField(record, 'enabled') === true || Number(readField(record, 'enabled')) === 1,
  }
}

function adaptFinding(value: unknown): AuditFinding {
  const record = expectRecord(value, '审计命中')
  return {
    findingId: readString(record, 'findingId', 'finding_id'),
    ruleCode: readString(record, 'ruleCode', 'rule_code'),
    ruleName: readString(record, 'ruleName', 'rule_name'),
    severity: readString(record, 'severity'),
    entityType: readString(record, 'entityType', 'entity_type'),
    entityId: readString(record, 'entityId', 'entity_id'),
    detail: readString(record, 'detail'),
    status: readString(record, 'status'),
    firstSeen: readString(record, 'firstSeen', 'first_seen'),
    lastSeen: readString(record, 'lastSeen', 'last_seen'),
    ackBy: readString(record, 'ackBy', 'ack_by'),
    ackTime: readString(record, 'ackTime', 'ack_time'),
    ackNote: readString(record, 'ackNote', 'ack_note'),
  }
}

export async function getAuditStats(): Promise<AuditStats> {
  const record = expectRecord(await request<unknown>({ url: '/audit/stats', method: 'GET' }), '审计统计')
  const statusCounts: Record<string, number> = {}
  for (const [status, value] of Object.entries(expectRecord(record.statusCounts ?? {}, '状态统计'))) {
    const count = Number(value)
    if (Number.isFinite(count)) statusCounts[status] = count
  }
  const lastRun = readField(record, 'lastRun')
  return {
    totalFindings: readNumber(record, 'totalFindings', 'total_findings'),
    openFindings: readNumber(record, 'openFindings', 'open_findings'),
    statusCounts,
    openBySeverity: expectRecordArray(record.openBySeverity ?? [], '严重度统计').map((item) => ({
      severity: readString(item, 'severity'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    openByRule: expectRecordArray(record.openByRule ?? [], '规则统计').map((item) => ({
      ruleCode: readString(item, 'ruleCode', 'rule_code'),
      ruleName: readString(item, 'ruleName', 'rule_name'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    trend: expectRecordArray(record.trend ?? [], '审计趋势').map((item) => ({
      day: readString(item, 'day'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    lastRun: lastRun === undefined ? null : adaptRun(lastRun),
    recentRuns: expectRecordArray(record.recentRuns ?? [], '最近跑批').map(adaptRun),
  }
}

export async function getAuditRules(): Promise<AuditRule[]> {
  const data = await request<unknown>({ url: '/audit/rules', method: 'GET' })
  return expectRecordArray(data, '审计规则').map(adaptRule)
}

export async function getAuditFindings(params: AuditFindingQuery = {}): Promise<AuditFinding[]> {
  const data = await request<unknown>({
    url: '/audit/findings',
    method: 'GET',
    params: { status: params.status || undefined, limit: params.limit ?? 100 },
  })
  return expectRecordArray(data, '审计命中').map(adaptFinding)
}

export function ackFinding(findingId: string, status: AuditAckStatus, note: string): Promise<number> {
  return request<number>({
    url: `/audit/findings/${encodeURIComponent(findingId)}/ack`,
    method: 'POST',
    params: { status, note: note || undefined },
  })
}

export async function runAuditRules(): Promise<AuditRunResult> {
  const record = expectRecord(await request<unknown>({ url: '/audit/run', method: 'POST' }), '审计跑批结果')
  return {
    runId: readString(record, 'runId', 'run_id'),
    ruleCount: readNumber(record, 'ruleCount', 'rule_count'),
    hitCount: readNumber(record, 'hitCount', 'hit_count'),
    newCount: readNumber(record, 'newCount', 'new_count'),
    openCount: readNumber(record, 'openCount', 'open_count'),
    status: readString(record, 'status'),
    operator: readString(record, 'operator'),
  }
}

export async function getAuditRuns(limit = 20): Promise<AuditRun[]> {
  const data = await request<unknown>({ url: '/audit/runs', method: 'GET', params: { limit } })
  return expectRecordArray(data, '审计跑批').map(adaptRun)
}

export function getAuditTrace(entryId: string): Promise<AuditTrace> {
  return request<AuditTrace>({ url: `/audit/trace/${encodeURIComponent(entryId)}`, method: 'GET' })
}

export async function getAuditLogs(params: AuditLogQuery = {}): Promise<PageResult<AuditLog>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<AuditLogPageData>({
    url: '/audit/logs/page',
    method: 'GET',
    params: { page, size },
  })
  return {
    items: data.items ?? [],
    total: data.total ?? 0,
    page: data.page ?? page,
    size: data.size ?? size,
  }
}
