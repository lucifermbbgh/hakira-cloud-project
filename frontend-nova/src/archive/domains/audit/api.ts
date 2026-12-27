import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readAmount, readField, readNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'
import type {
  AuditFinding,
  AuditLog,
  AuditRule,
  AuditRun,
  AuditStats,
  AuditTrace,
  ChainBlock,
  ChainReconcile,
  ChainVerification,
} from './types'

function readBoolean(record: UnknownRecord, ...keys: string[]): boolean {
  const value = readField(record, ...keys)
  return value === true || value === 1 || value === '1' || value === 'true'
}

function toAuditRun(value: unknown): AuditRun {
  const record = expectRecord(value, '审计跑批')
  return {
    runId: readString(record, 'runId', 'run_id'),
    ruleCount: readNumber(record, 'ruleCount', 'rule_count'),
    hitCount: readNumber(record, 'hitCount', 'hit_count'),
    newCount: readNumber(record, 'newCount', 'new_count'),
    startTime: readString(record, 'startTime', 'start_time'),
    endTime: readString(record, 'endTime', 'end_time'),
    status: readString(record, 'status'),
    errorMsg: readString(record, 'errorMsg', 'error_msg', 'error'),
  }
}

function toAuditRule(value: unknown): AuditRule {
  const record = expectRecord(value, '审计规则')
  return {
    ruleCode: readString(record, 'ruleCode', 'rule_code'),
    ruleName: readString(record, 'ruleName', 'rule_name'),
    severity: readString(record, 'severity'),
    entityType: readString(record, 'entityType', 'entity_type'),
    enabled: readBoolean(record, 'enabled'),
  }
}

function toAuditFinding(value: unknown): AuditFinding {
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

function toAuditLog(value: unknown): AuditLog {
  const record = expectRecord(value, '操作审计日志')
  return {
    logId: readNumber(record, 'logId', 'log_id'),
    operation: readString(record, 'operation'),
    operator: readString(record, 'operator'),
    entityType: readString(record, 'entityType', 'entity_type'),
    entityId: readString(record, 'entityId', 'entity_id'),
    detail: readString(record, 'detail'),
    createTime: readString(record, 'createTime', 'create_time'),
  }
}

export async function getAuditStats(): Promise<AuditStats> {
  const record = expectRecord(await request<unknown>({ url: '/audit/stats', method: 'GET' }), '审计统计')
  const statusCounts: Record<string, number> = {}
  for (const [status, value] of Object.entries(expectRecord(readField(record, 'statusCounts') ?? {}, '状态统计'))) {
    const count = Number(value)
    if (Number.isFinite(count)) statusCounts[status] = count
  }
  const lastRun = readField(record, 'lastRun')
  return {
    totalFindings: readNumber(record, 'totalFindings', 'total_findings'),
    openFindings: readNumber(record, 'openFindings', 'open_findings'),
    statusCounts,
    openBySeverity: expectRecordArray(readField(record, 'openBySeverity') ?? [], '严重度统计').map((item) => ({
      severity: readString(item, 'severity'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    openByRule: expectRecordArray(readField(record, 'openByRule') ?? [], '规则统计').map((item) => ({
      ruleCode: readString(item, 'ruleCode', 'rule_code'),
      ruleName: readString(item, 'ruleName', 'rule_name'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    trend: expectRecordArray(readField(record, 'trend') ?? [], '审计趋势').map((item) => ({
      day: readString(item, 'day'),
      count: readNumber(item, 'count', 'cnt'),
    })),
    lastRun: lastRun ? toAuditRun(lastRun) : null,
    recentRuns: expectRecordArray(readField(record, 'recentRuns') ?? [], '最近跑批').map(toAuditRun),
  }
}

export async function getAuditRules(): Promise<AuditRule[]> {
  const data = await request<unknown>({ url: '/audit/rules', method: 'GET' })
  return expectRecordArray(data, '审计规则').map(toAuditRule)
}

export async function getAuditFindings(params: { status?: string; limit?: number } = {}): Promise<AuditFinding[]> {
  const data = await request<unknown>({
    url: '/audit/findings',
    method: 'GET',
    params: { status: params.status || undefined, limit: params.limit ?? 100 },
  })
  return expectRecordArray(data, '审计命中').map(toAuditFinding)
}

export async function getAuditRuns(limit = 20): Promise<AuditRun[]> {
  const data = await request<unknown>({ url: '/audit/runs', method: 'GET', params: { limit } })
  return expectRecordArray(data, '审计跑批').map(toAuditRun)
}

export async function getAuditLogs(params: { page?: number; size?: number } = {}): Promise<PageResult<AuditLog>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/audit/logs/page', method: 'GET', params: { page, size } })
  const record = expectRecord(data, '操作审计日志分页')
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], '操作审计日志').map(toAuditLog),
    total: readNumber(record, 'total'),
    page: readNumber(record, 'page') || page,
    size: readNumber(record, 'size') || size,
  }
}

export async function getAuditTrace(entryId: string): Promise<AuditTrace> {
  const data = await request<unknown>({ url: `/audit/trace/${encodeURIComponent(entryId)}`, method: 'GET' })
  const record = expectRecord(data, '凭证追溯')
  return {
    entryId: readString(record, 'entryId', 'entry_id'),
    voucherNo: readString(record, 'voucherNo', 'voucher_no'),
    entryDate: readString(record, 'entryDate', 'entry_date'),
    description: readString(record, 'description'),
    status: readString(record, 'status'),
    totalDebit: readAmount(record, 'totalDebit', 'total_debit'),
    totalCredit: readAmount(record, 'totalCredit', 'total_credit'),
    lines: expectRecordArray(readField(record, 'lines') ?? [], '会计分录').map((line) => ({
      lineId: readNumber(line, 'lineId', 'line_id'),
      subjectCode: readString(line, 'subjectCode', 'subject_code'),
      subjectName: readString(line, 'subjectName', 'subject_name'),
      debitAmount: readAmount(line, 'debitAmount', 'debit_amount'),
      creditAmount: readAmount(line, 'creditAmount', 'credit_amount'),
      aux: expectRecordArray(readField(line, 'aux') ?? [], '辅助核算').map((aux) => ({
        dimensionCode: readString(aux, 'dimensionCode', 'dimension_code'),
        valueCode: readString(aux, 'valueCode', 'value_code'),
      })),
    })),
    movements: expectRecordArray(readField(record, 'movements') ?? [], '库存流水').map((movement) => ({
      movementId: readString(movement, 'movementId', 'movement_id'),
      direction: readString(movement, 'direction'),
      quantity: readAmount(movement, 'quantity'),
      itemCode: readString(movement, 'itemCode', 'item_code'),
      itemName: readString(movement, 'itemName', 'item_name'),
    })),
  }
}

export async function verifyChain(): Promise<ChainVerification> {
  const record = expectRecord(await request<unknown>({ url: '/chain/verify', method: 'GET' }), '链校验')
  return {
    valid: readBoolean(record, 'valid'),
    chainValid: readBoolean(record, 'chainValid'),
    blockCount: readNumber(record, 'blockCount'),
    recordCount: readNumber(record, 'recordCount'),
    voucherRecords: readNumber(record, 'voucherRecords'),
    matchedVouchers: readNumber(record, 'matchedVouchers'),
    mismatchedVouchers: readNumber(record, 'mismatchedVouchers'),
    auditRecords: readNumber(record, 'auditRecords'),
    matchedAudit: readNumber(record, 'matchedAudit'),
    mismatchedAudit: readNumber(record, 'mismatchedAudit'),
    periodRecords: readNumber(record, 'periodRecords'),
    periodsAnchoredCurrent: readNumber(record, 'periodsAnchoredCurrent'),
    matchedPeriods: readNumber(record, 'matchedPeriods'),
    mismatchedPeriods: readNumber(record, 'mismatchedPeriods'),
    unanchoredPeriods: Array.isArray(record.unanchoredPeriods) ? record.unanchoredPeriods.map(String) : [],
    unanchoredVouchers: readNumber(record, 'unanchoredVouchers'),
    unanchoredAuditEvents: readNumber(record, 'unanchoredAuditEvents'),
    checkedAt: readString(record, 'checkedAt'),
    issues: expectRecordArray(readField(record, 'issues') ?? [], '链校验问题').map((issue) => ({
      type: readString(issue, 'type'),
      blockHeight: readNumber(issue, 'blockHeight'),
      recordType: readString(issue, 'recordType'),
      bizKey: readString(issue, 'bizKey'),
      message: readString(issue, 'message'),
      anchoredHash: readString(issue, 'anchoredHash'),
      currentHash: readString(issue, 'currentHash'),
    })),
  }
}

export async function getChainBlocks(params: { page?: number; size?: number } = {}): Promise<PageResult<ChainBlock>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/chain/blocks', method: 'GET', params: { page, size } })
  const record = expectRecord(data, '链区块分页')
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], '链区块').map((block) => ({
      height: readNumber(block, 'height'),
      blockHash: readString(block, 'blockHash'),
      prevHash: readString(block, 'prevHash'),
      merkleRoot: readString(block, 'merkleRoot'),
      anchorType: readString(block, 'anchorType'),
      period: readString(block, 'period'),
      itemCount: readNumber(block, 'itemCount'),
      note: readString(block, 'note'),
      createdAt: readString(block, 'createdAt'),
    })),
    total: readNumber(record, 'total'),
    page: readNumber(record, 'page') || page,
    size: readNumber(record, 'size') || size,
  }
}

export async function getChainReconciles(limit = 50): Promise<ChainReconcile[]> {
  const data = await request<unknown>({ url: '/chain/reconciles', method: 'GET', params: { limit } })
  return expectRecordArray(data, '链对账历史').map((record) => ({
    runId: readString(record, 'runId', 'id'),
    runTime: readString(record, 'runTime', 'createdAt'),
    chainValid: readBoolean(record, 'chainValid'),
    blockCount: readNumber(record, 'blockCount'),
    recordCount: readNumber(record, 'recordCount'),
    anchoredVouchers: readNumber(record, 'anchoredVouchers'),
    matchedVouchers: readNumber(record, 'matchedVouchers'),
    mismatchedVouchers: readNumber(record, 'mismatchedVouchers'),
    unanchoredVouchers: readNumber(record, 'unanchoredVouchers'),
    status: readString(record, 'status'),
    detail: readString(record, 'detail'),
  }))
}
