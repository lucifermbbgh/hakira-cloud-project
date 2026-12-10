import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'
import type { ReconciliationResult, ReconciliationRun } from '@/types/task'

function readNumber(record: UnknownRecord, ...keys: string[]): number {
  const value = Number(readField(record, ...keys))
  return Number.isFinite(value) ? value : 0
}

function adaptRun(value: unknown): ReconciliationRun {
  const record = expectRecord(value, '对账运行')
  return {
    runId: readString(record, 'runId', 'run_id'),
    startTime: readString(record, 'startTime', 'start_time'),
    endTime: readString(record, 'endTime', 'end_time'),
    ruleCount: readNumber(record, 'ruleCount', 'rule_count'),
    hitCount: readNumber(record, 'hitCount', 'hit_count'),
    status: readString(record, 'status'),
  }
}

export async function getReconciliationRuns(): Promise<ReconciliationRun[]> {
  const data = await request<unknown>({ url: '/task/reconciliation/runs', method: 'GET' })
  return expectRecordArray(data, '对账运行').map(adaptRun)
}

export async function runReconciliation(): Promise<ReconciliationRun> {
  const data = await request<unknown>({ url: '/task/reconciliation/run', method: 'POST' })
  return adaptRun(data)
}

export async function getReconciliationResults(runId?: string): Promise<ReconciliationResult[]> {
  const data = await request<unknown>({
    url: '/task/reconciliation/results',
    method: 'GET',
    params: { runId: runId || undefined },
  })
  return expectRecordArray(data, '对账结果').map((record) => ({
    ruleCode: readString(record, 'ruleCode', 'rule_code'),
    ruleName: readString(record, 'ruleName', 'rule_name'),
    status: readString(record, 'status'),
    hitCount: readNumber(record, 'hitCount', 'hit_count'),
    detail: readString(record, 'detail'),
    createdAt: readString(record, 'createdAt', 'created_at'),
  }))
}
