export interface ReconciliationRun {
  runId: string
  startTime: string
  endTime: string
  ruleCount: number
  hitCount: number
  status: string
}

export interface ReconciliationResult {
  ruleCode: string
  ruleName: string
  status: string
  hitCount: number
  detail: string
  createdAt: string
}
