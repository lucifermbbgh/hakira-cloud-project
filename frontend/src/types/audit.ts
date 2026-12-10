export type AuditAckStatus = 'ACK' | 'FALSE_POSITIVE' | 'RESOLVED'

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

export interface AuditRunResult {
  runId: string
  ruleCount: number
  hitCount: number
  newCount: number
  openCount: number
  status: string
  operator: string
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

export interface AuditFindingQuery {
  status?: string
  limit?: number
}

export interface AuditLogQuery {
  page?: number
  size?: number
}
