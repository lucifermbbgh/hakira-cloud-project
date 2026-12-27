export interface AuditRule {
  ruleCode: string
  ruleName: string
  severity: string
  entityType: string
  enabled: boolean
}

export interface AuditFinding {
  findingId: string
  ruleCode: string
  ruleName: string
  severity: string
  entityType: string
  entityId: string
  detail: string
  status: string
  firstSeen: string
  lastSeen: string
  ackBy: string
  ackTime: string
  ackNote: string
}

export interface AuditRun {
  runId: string
  ruleCount: number
  hitCount: number
  newCount: number
  startTime: string
  endTime: string
  status: string
  errorMsg: string
}

export interface AuditSeverityCount {
  severity: string
  count: number
}

export interface AuditRuleCount {
  ruleCode: string
  ruleName: string
  count: number
}

export interface AuditTrendItem {
  day: string
  count: number
}

export interface AuditStats {
  totalFindings: number
  openFindings: number
  statusCounts: Record<string, number>
  openBySeverity: AuditSeverityCount[]
  openByRule: AuditRuleCount[]
  trend: AuditTrendItem[]
  lastRun: AuditRun | null
  recentRuns: AuditRun[]
}

export interface AuditLog {
  logId: number
  operation: string
  operator: string
  entityType: string
  entityId: string
  detail: string
  createTime: string
}

export interface AuditTraceAux {
  dimensionCode: string
  valueCode: string
}

export interface AuditTraceLine {
  lineId: number
  subjectCode: string
  subjectName: string
  debitAmount: string | null
  creditAmount: string | null
  aux: AuditTraceAux[]
}

export interface AuditTraceMovement {
  movementId: string
  direction: string
  quantity: string | null
  itemCode: string
  itemName: string
}

export interface AuditTrace {
  entryId: string
  voucherNo: string
  entryDate: string
  description: string
  status: string
  totalDebit: string | null
  totalCredit: string | null
  lines: AuditTraceLine[]
  movements: AuditTraceMovement[]
}

export interface ChainIssue {
  type: string
  blockHeight: number
  recordType: string
  bizKey: string
  message: string
  anchoredHash: string
  currentHash: string
}

export interface ChainVerification {
  valid: boolean
  chainValid: boolean
  blockCount: number
  recordCount: number
  voucherRecords: number
  matchedVouchers: number
  mismatchedVouchers: number
  auditRecords: number
  matchedAudit: number
  mismatchedAudit: number
  periodRecords: number
  periodsAnchoredCurrent: number
  matchedPeriods: number
  mismatchedPeriods: number
  unanchoredPeriods: string[]
  unanchoredVouchers: number
  unanchoredAuditEvents: number
  checkedAt: string
  issues: ChainIssue[]
}

export interface ChainBlock {
  height: number
  blockHash: string
  prevHash: string
  merkleRoot: string
  anchorType: string
  period: string
  itemCount: number
  note: string
  createdAt: string
}

export interface ChainReconcile {
  runId: string
  runTime: string
  chainValid: boolean
  blockCount: number
  recordCount: number
  anchoredVouchers: number
  matchedVouchers: number
  mismatchedVouchers: number
  unanchoredVouchers: number
  status: string
  detail: string
}
