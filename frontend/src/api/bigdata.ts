import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface BigDataList<T> {
  items: T[]
  limit: number
  total: number
}

export interface StreamRun {
  runId: string
  jobCode: string
  jobVersion: string
  runMode: string
  logicalRunKey: string
  attempt: number
  status: string
  flinkJobId: string
  checkpointNo: number | null
  checkpointAt: string
  watermarkAt: string
  committedOffsets: string
  inputCount: number
  outputCount: number
  duplicateCount: number
  lateCount: number
  dlqCount: number
  startedAt: string
  heartbeatAt: string
  finishedAt: string
  errorCode: string
  errorMsg: string
  triggeredBy: string
  stale: boolean
}

export interface DlqItem {
  dlqId: number
  topic: string
  partitionNo: number
  kafkaOffset: number
  eventId: string
  reasonCode: string
  reasonDetail: string
  rawPayload: string
  ingestRunId: string
  status: string
  firstSeenAt: string
  lastSeenAt: string
  resolvedAt: string
  resolvedBy: string
  resolveReason: string
}

export interface Snapshot {
  snapshotId: string
  snapshotType: string
  targetDate: string
  asOf: string
  sourceRefsJson: unknown
  rowCount: number
  checksum: string
  qualityStatus: string
  status: string
  runId: string
  createdBy: string
  createdAt: string
}

export interface SnapshotDetail extends Snapshot {
  lineage: Array<{ lineageId: number; targetType: string; targetId: string; sourceType: string; sourceId: string; relation: string; jobCode: string; runId: string; createdAt: string }>
}

export interface QualityResult {
  resultId: number
  scope: string
  dataset: string
  targetDate: string
  ruleCode: string
  severity: string
  status: string
  checkedCount: number
  failedCount: number
  detail: string
  runId: string
  asOf: string
  createdAt: string
}

export interface PipelineRun {
  runId: string
  pipelineDefinitionId: string
  tradeDate: string
  stage: string
  runKey: string
  status: string
  attempt: number
  currentAttemptId: string
  runMode: string
  dataCutoff: string
  triggeredBy: string
  createdAt: string
  updatedAt: string
}

export interface PipelineAttempt {
  attemptId: string
  runId: string
  attempt: number
  status: string
  startedAt: string
  finishedAt: string
  dataCutoff: string
  inputSnapshotIds: unknown
  outputSnapshotId: string
  errorCode: string
  errorMsg: string
  triggeredBy: string
  createdAt: string
  metrics: Record<string, unknown> | null
}

export interface PipelineRunDetail extends PipelineRun {
  attempts: PipelineAttempt[]
}

function numberValue(record: UnknownRecord, key: string): number {
  return Number(readField(record, key) ?? 0)
}

function optionalNumber(record: UnknownRecord, key: string): number | null {
  const value = readField(record, key)
  return value === undefined || value === null || value === '' ? null : Number(value)
}

function booleanValue(record: UnknownRecord, key: string): boolean {
  const value = readField(record, key)
  return value === true || Number(value) === 1
}

function toList<T>(value: unknown, label: string, map: (record: UnknownRecord) => T): BigDataList<T> {
  const record = expectRecord(value, label)
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], label).map(map),
    limit: numberValue(record, 'limit'),
    total: numberValue(record, 'total'),
  }
}

function toStreamRun(record: UnknownRecord): StreamRun {
  return {
    runId: readString(record, 'runId'), jobCode: readString(record, 'jobCode'), jobVersion: readString(record, 'jobVersion'),
    runMode: readString(record, 'runMode'), logicalRunKey: readString(record, 'logicalRunKey'), attempt: numberValue(record, 'attempt'),
    status: readString(record, 'status'), flinkJobId: readString(record, 'flinkJobId'), checkpointNo: optionalNumber(record, 'checkpointNo'),
    checkpointAt: readString(record, 'checkpointAt'), watermarkAt: readString(record, 'watermarkAt'),
    committedOffsets: typeof readField(record, 'committedOffsets') === 'string' ? readString(record, 'committedOffsets') : '',
    inputCount: numberValue(record, 'inputCount'), outputCount: numberValue(record, 'outputCount'), duplicateCount: numberValue(record, 'duplicateCount'),
    lateCount: numberValue(record, 'lateCount'), dlqCount: numberValue(record, 'dlqCount'), startedAt: readString(record, 'startedAt'),
    heartbeatAt: readString(record, 'heartbeatAt'), finishedAt: readString(record, 'finishedAt'), errorCode: readString(record, 'errorCode'),
    errorMsg: readString(record, 'errorMsg'), triggeredBy: readString(record, 'triggeredBy'), stale: booleanValue(record, 'stale'),
  }
}

function toDlqItem(record: UnknownRecord): DlqItem {
  return {
    dlqId: numberValue(record, 'dlqId'), topic: readString(record, 'topic'), partitionNo: numberValue(record, 'partitionNo'),
    kafkaOffset: numberValue(record, 'kafkaOffset'), eventId: readString(record, 'eventId'), reasonCode: readString(record, 'reasonCode'),
    reasonDetail: readString(record, 'reasonDetail'), rawPayload: readString(record, 'rawPayload'), ingestRunId: readString(record, 'ingestRunId'),
    status: readString(record, 'status'), firstSeenAt: readString(record, 'firstSeenAt'), lastSeenAt: readString(record, 'lastSeenAt'),
    resolvedAt: readString(record, 'resolvedAt'), resolvedBy: readString(record, 'resolvedBy'), resolveReason: readString(record, 'resolveReason'),
  }
}

function toSnapshot(record: UnknownRecord): Snapshot {
  return {
    snapshotId: readString(record, 'snapshotId'), snapshotType: readString(record, 'snapshotType'), targetDate: readString(record, 'targetDate'),
    asOf: readString(record, 'asOf'), sourceRefsJson: readField(record, 'sourceRefsJson'), rowCount: numberValue(record, 'rowCount'),
    checksum: readString(record, 'checksum'), qualityStatus: readString(record, 'qualityStatus'), status: readString(record, 'status'),
    runId: readString(record, 'runId'), createdBy: readString(record, 'createdBy'), createdAt: readString(record, 'createdAt'),
  }
}

function toQualityResult(record: UnknownRecord): QualityResult {
  return {
    resultId: numberValue(record, 'resultId'), scope: readString(record, 'scope'), dataset: readString(record, 'dataset'),
    targetDate: readString(record, 'targetDate'), ruleCode: readString(record, 'ruleCode'), severity: readString(record, 'severity'),
    status: readString(record, 'status'), checkedCount: numberValue(record, 'checkedCount'), failedCount: numberValue(record, 'failedCount'),
    detail: readString(record, 'detail'), runId: readString(record, 'runId'), asOf: readString(record, 'asOf'), createdAt: readString(record, 'createdAt'),
  }
}

function toPipelineRun(record: UnknownRecord): PipelineRun {
  return {
    runId: readString(record, 'runId'), pipelineDefinitionId: readString(record, 'pipelineDefinitionId'), tradeDate: readString(record, 'tradeDate'),
    stage: readString(record, 'stage'), runKey: readString(record, 'runKey'), status: readString(record, 'status'), attempt: numberValue(record, 'attempt'),
    currentAttemptId: readString(record, 'currentAttemptId'), runMode: readString(record, 'runMode'), dataCutoff: readString(record, 'dataCutoff'),
    triggeredBy: readString(record, 'triggeredBy'), createdAt: readString(record, 'createdAt'), updatedAt: readString(record, 'updatedAt'),
  }
}

function toPipelineAttempt(record: UnknownRecord): PipelineAttempt {
  const metrics = readField(record, 'metrics')
  return {
    attemptId: readString(record, 'attemptId'), runId: readString(record, 'runId'), attempt: numberValue(record, 'attempt'),
    status: readString(record, 'status'), startedAt: readString(record, 'startedAt'), finishedAt: readString(record, 'finishedAt'),
    dataCutoff: readString(record, 'dataCutoff'), inputSnapshotIds: readField(record, 'inputSnapshotIds'), outputSnapshotId: readString(record, 'outputSnapshotId'),
    errorCode: readString(record, 'errorCode'), errorMsg: readString(record, 'errorMsg'), triggeredBy: readString(record, 'triggeredBy'),
    createdAt: readString(record, 'createdAt'), metrics: metrics && typeof metrics === 'object' && !Array.isArray(metrics) ? metrics as Record<string, unknown> : null,
  }
}

export async function getStreamJobs(): Promise<StreamRun[]> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/jobs', method: 'GET' })
  return expectRecordArray(data, '流作业最新记录').map(toStreamRun)
}

export async function getStreamRuns(params: { jobCode?: string; status?: string; limit?: number } = {}): Promise<BigDataList<StreamRun>> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/runs', method: 'GET', params })
  return toList(data, '流作业运行列表', toStreamRun)
}

export async function getDlq(params: { status?: string; limit?: number } = {}): Promise<BigDataList<DlqItem>> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/dlq', method: 'GET', params })
  return toList(data, 'DLQ 列表', toDlqItem)
}

export async function getSnapshots(params: { type?: string; tradeDate?: string; limit?: number } = {}): Promise<BigDataList<Snapshot>> {
  const data = await request<unknown>({ url: '/quant/bigdata/snapshots', method: 'GET', params })
  return toList(data, '数据快照列表', toSnapshot)
}

export async function getSnapshotDetail(snapshotId: string): Promise<SnapshotDetail> {
  const record = expectRecord(await request<unknown>({ url: `/quant/bigdata/snapshots/${encodeURIComponent(snapshotId)}`, method: 'GET' }), '快照详情')
  return {
    ...toSnapshot(record),
    lineage: expectRecordArray(readField(record, 'lineage') ?? [], '快照血缘').map((row) => ({
      lineageId: numberValue(row, 'lineageId'), targetType: readString(row, 'targetType'), targetId: readString(row, 'targetId'),
      sourceType: readString(row, 'sourceType'), sourceId: readString(row, 'sourceId'), relation: readString(row, 'relation'),
      jobCode: readString(row, 'jobCode'), runId: readString(row, 'runId'), createdAt: readString(row, 'createdAt'),
    })),
  }
}

export async function getQuality(params: { dataset?: string; targetDate?: string; limit?: number } = {}): Promise<BigDataList<QualityResult>> {
  const data = await request<unknown>({ url: '/quant/bigdata/quality', method: 'GET', params })
  return toList(data, '数据质量结果', toQualityResult)
}

export async function getPipelineRuns(params: { pipelineDefinitionId?: string; tradeDate?: string; limit?: number } = {}): Promise<BigDataList<PipelineRun>> {
  const data = await request<unknown>({ url: '/quant/bigdata/pipeline-runs', method: 'GET', params })
  return toList(data, '日终运行账本', toPipelineRun)
}

export async function getPipelineRunDetail(runId: string): Promise<PipelineRunDetail> {
  const record = expectRecord(await request<unknown>({ url: `/quant/bigdata/pipeline-runs/${encodeURIComponent(runId)}`, method: 'GET' }), '日终运行详情')
  return {
    ...toPipelineRun(record),
    attempts: expectRecordArray(readField(record, 'attempts') ?? [], '日终运行尝试').map(toPipelineAttempt),
  }
}
