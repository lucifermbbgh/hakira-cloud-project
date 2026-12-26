import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readBoolean, readField, readNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface StreamJob {
  runId: string
  jobCode: string
  jobVersion: string
  runMode: string
  status: string
  stale: boolean
  checkpointNo: number
  checkpointAt: string
  heartbeatAt: string
  startedAt: string
  inputCount: number
  outputCount: number
  duplicateCount: number
  lateCount: number
  dlqCount: number
  errorCode: string
  errorMsg: string
}

export interface DlqItem {
  dlqId: string
  eventId: string
  ingestRunId: string
  topic: string
  reasonCode: string
  reasonDetail: string
  status: string
  firstSeenAt: string
  lastSeenAt: string
}

export interface SnapshotItem {
  snapshotId: string
  snapshotType: string
  targetDate: string
  asOf: string
  rowCount: number
  checksum: string
  qualityStatus: string
  status: string
  createdAt: string
}

export interface QualityItem {
  resultId: string
  runId: string
  dataset: string
  targetDate: string
  asOf: string
  ruleCode: string
  scope: string
  severity: string
  status: string
  checkedCount: number
  failedCount: number
  detail: string
}

export interface PipelineRun {
  runId: string
  pipelineDefinitionId: string
  runKey: string
  runMode: string
  stage: string
  status: string
  tradeDate: string
  dataCutoff: string
  attempt: number
  updatedAt: string
}

export interface LimitedList<T> {
  items: T[]
  limit: number
  total: number
}

export interface DataHealthSummary {
  jobs: StreamJob[]
  runs: LimitedList<StreamJob>
  dlq: LimitedList<DlqItem>
  snapshots: LimitedList<SnapshotItem>
  quality: LimitedList<QualityItem>
  pipelines: LimitedList<PipelineRun>
}

function listRecord(value: unknown, label: string): UnknownRecord {
  return expectRecord(value, label)
}

function listItems(value: UnknownRecord, label: string): UnknownRecord[] {
  return expectRecordArray(readField(value, 'items') ?? [], label)
}

function toStreamJob(record: UnknownRecord): StreamJob {
  return {
    runId: readString(record, 'runId'), jobCode: readString(record, 'jobCode'), jobVersion: readString(record, 'jobVersion'),
    runMode: readString(record, 'runMode'), status: readString(record, 'status'), stale: readBoolean(record, 'stale'),
    checkpointNo: readNumber(record, 'checkpointNo'), checkpointAt: readString(record, 'checkpointAt'),
    heartbeatAt: readString(record, 'heartbeatAt'), startedAt: readString(record, 'startedAt'),
    inputCount: readNumber(record, 'inputCount'), outputCount: readNumber(record, 'outputCount'),
    duplicateCount: readNumber(record, 'duplicateCount'), lateCount: readNumber(record, 'lateCount'),
    dlqCount: readNumber(record, 'dlqCount'), errorCode: readString(record, 'errorCode'), errorMsg: readString(record, 'errorMsg'),
  }
}

function toDlq(record: UnknownRecord): DlqItem {
  return {
    dlqId: readString(record, 'dlqId'), eventId: readString(record, 'eventId'), ingestRunId: readString(record, 'ingestRunId'),
    topic: readString(record, 'topic'), reasonCode: readString(record, 'reasonCode'), reasonDetail: readString(record, 'reasonDetail'),
    status: readString(record, 'status'), firstSeenAt: readString(record, 'firstSeenAt'), lastSeenAt: readString(record, 'lastSeenAt'),
  }
}

function toSnapshot(record: UnknownRecord): SnapshotItem {
  return {
    snapshotId: readString(record, 'snapshotId'), snapshotType: readString(record, 'snapshotType'),
    targetDate: readString(record, 'targetDate'), asOf: readString(record, 'asOf'), rowCount: readNumber(record, 'rowCount'),
    checksum: readString(record, 'checksum'), qualityStatus: readString(record, 'qualityStatus'),
    status: readString(record, 'status'), createdAt: readString(record, 'createdAt'),
  }
}

function toQuality(record: UnknownRecord): QualityItem {
  return {
    resultId: readString(record, 'resultId'), runId: readString(record, 'runId'), dataset: readString(record, 'dataset'),
    targetDate: readString(record, 'targetDate'), asOf: readString(record, 'asOf'), ruleCode: readString(record, 'ruleCode'),
    scope: readString(record, 'scope'), severity: readString(record, 'severity'), status: readString(record, 'status'),
    checkedCount: readNumber(record, 'checkedCount'), failedCount: readNumber(record, 'failedCount'), detail: readString(record, 'detail'),
  }
}

function toPipeline(record: UnknownRecord): PipelineRun {
  return {
    runId: readString(record, 'runId'), pipelineDefinitionId: readString(record, 'pipelineDefinitionId'),
    runKey: readString(record, 'runKey'), runMode: readString(record, 'runMode'), stage: readString(record, 'stage'),
    status: readString(record, 'status'), tradeDate: readString(record, 'tradeDate'), dataCutoff: readString(record, 'dataCutoff'),
    attempt: readNumber(record, 'attempt'), updatedAt: readString(record, 'updatedAt'),
  }
}

function limited<T>(record: UnknownRecord, label: string, mapper: (item: UnknownRecord) => T): LimitedList<T> {
  return { items: listItems(record, label).map(mapper), limit: readNumber(record, 'limit'), total: readNumber(record, 'total') }
}

async function getLimited<T>(path: string, label: string, mapper: (item: UnknownRecord) => T): Promise<LimitedList<T>> {
  const data = await request<unknown>({ url: path, method: 'GET' })
  if (Array.isArray(data)) {
    const items = expectRecordArray(data, label).map(mapper)
    return { items, limit: items.length, total: items.length }
  }
  return limited(listRecord(data, label), label, mapper)
}

export async function getStreamJobs(): Promise<StreamJob[]> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/jobs', method: 'GET' })
  return expectRecordArray(data, '流作业').map(toStreamJob)
}

export function getStreamRuns(limit = 20): Promise<LimitedList<StreamJob>> {
  return getLimited(`/quant/bigdata/stream/runs?limit=${limit}`, '流作业账本', toStreamJob)
}

export function getOpenDlq(limit = 20): Promise<LimitedList<DlqItem>> {
  return getLimited(`/quant/bigdata/stream/dlq?status=OPEN&limit=${limit}`, 'DLQ', toDlq)
}

export function getSnapshots(limit = 5): Promise<LimitedList<SnapshotItem>> {
  return getLimited(`/quant/bigdata/snapshots?limit=${limit}`, '数据快照', toSnapshot)
}

export function getQualityResults(limit = 5): Promise<LimitedList<QualityItem>> {
  return getLimited(`/quant/bigdata/quality?limit=${limit}`, '质量结果', toQuality)
}

export function getPipelineRuns(limit = 5): Promise<LimitedList<PipelineRun>> {
  return getLimited(`/quant/bigdata/pipeline-runs?limit=${limit}`, 'pipeline 账本', toPipeline)
}

export async function getDataHealthSummary(): Promise<DataHealthSummary> {
  const [jobs, runs, dlq, snapshots, quality, pipelines] = await Promise.all([
    getStreamJobs(), getStreamRuns(), getOpenDlq(), getSnapshots(), getQualityResults(), getPipelineRuns(),
  ])
  return { jobs, runs, dlq, snapshots, quality, pipelines }
}

export function getLiveStreamJob(summary: Pick<DataHealthSummary, 'jobs' | 'runs'>): StreamJob | undefined {
  return summary.runs.items.find((item) => item.runMode === 'LIVE' && item.status === 'RUNNING')
    ?? summary.runs.items.find((item) => item.runMode === 'LIVE')
    ?? summary.jobs.find((item) => item.runMode === 'LIVE')
}

export function isTestEvidence(item: DlqItem): boolean {
  return /(^|[-_])TEST([-_]|$)/i.test(`${item.eventId} ${item.ingestRunId}`)
}
