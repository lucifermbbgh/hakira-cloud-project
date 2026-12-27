import { request } from '@/api/http'
import { getErrorMessage } from '@/api/result'
import { expectRecord, expectRecordArray, readAmount, readField, readNumber, readOptionalNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface LimitedArchiveList<T> {
  items: T[]
  limit: number
  total: number
}

export interface StreamRunArchive {
  runId: string
  jobCode: string
  jobVersion: string
  runMode: string
  logicalRunKey: string
  attempt: number
  status: string
  stale: boolean
  flinkJobId: string
  checkpointNo: number | null
  checkpointAt: string
  watermarkAt: string
  heartbeatAt: string
  startedAt: string
  finishedAt: string
  inputCount: number
  outputCount: number
  duplicateCount: number
  lateCount: number
  dlqCount: number
  errorCode: string
  errorMsg: string
  triggeredBy: string
  replayOfRunId: string
  inputFromOffsets: string
  inputToOffsets: string
  committedOffsets: string
}

export interface DlqArchive {
  dlqId: string
  eventId: string
  ingestRunId: string
  topic: string
  partitionNo: number | null
  kafkaOffset: number | null
  reasonCode: string
  reasonDetail: string
  status: string
  firstSeenAt: string
  lastSeenAt: string
  resolvedAt: string
  resolvedBy: string
  resolveReason: string
}

export interface SnapshotArchive {
  snapshotId: string
  snapshotType: string
  targetDate: string
  asOf: string
  rowCount: number
  checksum: string
  qualityStatus: string
  status: string
  runId: string
  createdBy: string
  createdAt: string
}

export interface SnapshotLineageArchive {
  lineageId: string
  sourceType: string
  sourceId: string
  targetType: string
  targetId: string
  relation: string
  jobCode: string
  runId: string
  createdAt: string
}

export interface SnapshotDetailArchive extends SnapshotArchive {
  lineage: SnapshotLineageArchive[]
  sourceRefs: string[]
}

export interface QualityArchive {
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

export interface PipelineArchive {
  runId: string
  pipelineDefinitionId: string
  runKey: string
  runMode: string
  stage: string
  status: string
  tradeDate: string
  dataCutoff: string
  attempt: number
  currentAttemptId: string
  triggeredBy: string
  createdAt: string
  updatedAt: string
}

export interface PipelineAttemptArchive {
  attemptId: string
  runId: string
  attempt: number
  status: string
  startedAt: string
  finishedAt: string
  dataCutoff: string
  outputSnapshotId: string
  errorCode: string
  errorMsg: string
  triggeredBy: string
  metrics: Record<string, unknown>
}

export interface PipelineDetailArchive extends PipelineArchive {
  attempts: PipelineAttemptArchive[]
}

export interface BigDataArchive {
  jobs: StreamRunArchive[]
  runs: LimitedArchiveList<StreamRunArchive>
  dlq: LimitedArchiveList<DlqArchive>
  snapshots: LimitedArchiveList<SnapshotArchive>
  quality: LimitedArchiveList<QualityArchive>
  pipelines: LimitedArchiveList<PipelineArchive>
}

export interface SystemRoleArchive {
  id: number
  roleCode: string
  roleName: string
  remark: string
  status: number
  userCount: number
  permissionIds: number[]
  createTime: string
}

export interface SystemUserArchive {
  id: number | null
  username: string
  status: number
  registrationDate: string
  lastLoginDate: string
  roleIds: number[]
  roleError: string
}

export interface SystemPermissionArchive {
  id: number
  permCode: string
  permName: string
  permType: string
  parentCode: string
  path: string
  sort: number
  status: number
}

export interface UsersArchive {
  users: SystemUserArchive[]
  roles: SystemRoleArchive[]
  currentUsername: string
  currentRoles: string[]
}

export interface RolesArchive {
  roles: SystemRoleArchive[]
  permissions: SystemPermissionArchive[]
}

export interface SubjectArchive {
  code: string
  name: string
  category: string
  balanceDirection: string
}

export interface AuxiliaryValueArchive {
  code: string
  name: string
}

export interface AuxiliaryDimensionArchive {
  code: string
  name: string
  values: AuxiliaryValueArchive[]
}

export interface InstrumentArchive {
  code: string
  name: string
}

export interface DictionaryAccountArchive {
  accountId: string
  name: string
  cashTotal: string | null
  cashAvailable: string | null
}

export interface DictionaryArchive {
  subjects: SubjectArchive[]
  dimensions: AuxiliaryDimensionArchive[]
  instruments: InstrumentArchive[]
  accounts: DictionaryAccountArchive[]
}

function optionalNumber(record: UnknownRecord, key: string): number | null {
  return readOptionalNumber(record, key) ?? null
}

function booleanValue(record: UnknownRecord, key: string): boolean {
  const value = readField(record, key)
  return value === true || value === 1 || value === '1' || value === 'true'
}

function textValue(value: unknown): string {
  if (value === undefined || value === null || value === '') return ''
  if (typeof value === 'string') return value
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  return ''
}

function numberList(value: unknown): number[] {
  const values = Array.isArray(value) ? value : typeof value === 'string' ? value.split(',') : []
  return values.map(Number).filter(Number.isFinite)
}

function toStreamRun(record: UnknownRecord): StreamRunArchive {
  return {
    runId: readString(record, 'runId'), jobCode: readString(record, 'jobCode'),
    jobVersion: readString(record, 'jobVersion'), runMode: readString(record, 'runMode'),
    logicalRunKey: readString(record, 'logicalRunKey'), attempt: readNumber(record, 'attempt'),
    status: readString(record, 'status'), stale: booleanValue(record, 'stale'),
    flinkJobId: readString(record, 'flinkJobId'), checkpointNo: optionalNumber(record, 'checkpointNo'),
    checkpointAt: readString(record, 'checkpointAt'), watermarkAt: readString(record, 'watermarkAt'),
    heartbeatAt: readString(record, 'heartbeatAt'), startedAt: readString(record, 'startedAt'),
    finishedAt: readString(record, 'finishedAt'), inputCount: readNumber(record, 'inputCount'),
    outputCount: readNumber(record, 'outputCount'), duplicateCount: readNumber(record, 'duplicateCount'),
    lateCount: readNumber(record, 'lateCount'), dlqCount: readNumber(record, 'dlqCount'),
    errorCode: readString(record, 'errorCode'), errorMsg: readString(record, 'errorMsg'),
    triggeredBy: readString(record, 'triggeredBy'), replayOfRunId: readString(record, 'replayOfRunId'),
    inputFromOffsets: textValue(readField(record, 'inputFromOffsets')),
    inputToOffsets: textValue(readField(record, 'inputToOffsets')),
    committedOffsets: textValue(readField(record, 'committedOffsets')),
  }
}

function toDlq(record: UnknownRecord): DlqArchive {
  return {
    dlqId: readString(record, 'dlqId'), eventId: readString(record, 'eventId'),
    ingestRunId: readString(record, 'ingestRunId'), topic: readString(record, 'topic'),
    partitionNo: optionalNumber(record, 'partitionNo'), kafkaOffset: optionalNumber(record, 'kafkaOffset'),
    reasonCode: readString(record, 'reasonCode'), reasonDetail: readString(record, 'reasonDetail'),
    status: readString(record, 'status'), firstSeenAt: readString(record, 'firstSeenAt'),
    lastSeenAt: readString(record, 'lastSeenAt'), resolvedAt: readString(record, 'resolvedAt'),
    resolvedBy: readString(record, 'resolvedBy'), resolveReason: readString(record, 'resolveReason'),
  }
}

function toSnapshot(record: UnknownRecord): SnapshotArchive {
  return {
    snapshotId: readString(record, 'snapshotId'), snapshotType: readString(record, 'snapshotType'),
    targetDate: readString(record, 'targetDate'), asOf: readString(record, 'asOf'),
    rowCount: readNumber(record, 'rowCount'), checksum: readString(record, 'checksum'),
    qualityStatus: readString(record, 'qualityStatus'), status: readString(record, 'status'),
    runId: readString(record, 'runId'), createdBy: readString(record, 'createdBy'),
    createdAt: readString(record, 'createdAt'),
  }
}

function sourceReferences(value: unknown): string[] {
  if (typeof value === 'string') {
    const text = value.trim()
    if ((text.startsWith('{') && text.endsWith('}')) || (text.startsWith('[') && text.endsWith(']'))) {
      try {
        return sourceReferences(JSON.parse(text))
      } catch {
        return [value]
      }
    }
  }
  const values = Array.isArray(value) ? value : value === undefined || value === null || value === '' ? [] : [value]
  return values.flatMap((item) => {
    const direct = textValue(item)
    if (direct) return [direct]
    if (typeof item !== 'object' || item === null || Array.isArray(item)) return []
    const record = item as UnknownRecord
    const preferred = ['snapshotId', 'dataset', 'targetDate', 'topic', 'eventId', 'runId', 'source', 'type']
      .map((key) => textValue(record[key])).filter(Boolean)
    if (preferred.length) return [preferred.join(' · ')]
    return Object.entries(record).flatMap(([key, entry]) => {
      const text = textValue(entry)
      return text ? [`${key}: ${text}`] : []
    })
  })
}

function toQuality(record: UnknownRecord): QualityArchive {
  return {
    resultId: readString(record, 'resultId'), runId: readString(record, 'runId'),
    dataset: readString(record, 'dataset'), targetDate: readString(record, 'targetDate'),
    asOf: readString(record, 'asOf'), ruleCode: readString(record, 'ruleCode'),
    scope: readString(record, 'scope'), severity: readString(record, 'severity'),
    status: readString(record, 'status'), checkedCount: readNumber(record, 'checkedCount'),
    failedCount: readNumber(record, 'failedCount'), detail: readString(record, 'detail'),
  }
}

function toPipeline(record: UnknownRecord): PipelineArchive {
  return {
    runId: readString(record, 'runId'), pipelineDefinitionId: readString(record, 'pipelineDefinitionId'),
    runKey: readString(record, 'runKey'), runMode: readString(record, 'runMode'),
    stage: readString(record, 'stage'), status: readString(record, 'status'),
    tradeDate: readString(record, 'tradeDate'), dataCutoff: readString(record, 'dataCutoff'),
    attempt: readNumber(record, 'attempt'), currentAttemptId: readString(record, 'currentAttemptId'),
    triggeredBy: readString(record, 'triggeredBy'), createdAt: readString(record, 'createdAt'),
    updatedAt: readString(record, 'updatedAt'),
  }
}

function toLimitedList<T>(value: unknown, label: string, mapper: (record: UnknownRecord) => T): LimitedArchiveList<T> {
  if (Array.isArray(value)) {
    const items = expectRecordArray(value, label).map(mapper)
    return { items, limit: items.length, total: items.length }
  }
  const record = expectRecord(value, label)
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], label).map(mapper),
    limit: readNumber(record, 'limit'), total: readNumber(record, 'total'),
  }
}

export async function getStreamJobs(): Promise<StreamRunArchive[]> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/jobs', method: 'GET' })
  return expectRecordArray(data, '流作业').map(toStreamRun)
}

export async function getStreamRuns(limit = 100): Promise<LimitedArchiveList<StreamRunArchive>> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/runs', method: 'GET', params: { limit } })
  return toLimitedList(data, '流作业运行账本', toStreamRun)
}

export async function getStreamRunDetail(runId: string): Promise<StreamRunArchive> {
  const data = await request<unknown>({ url: `/quant/bigdata/stream/runs/${encodeURIComponent(runId)}`, method: 'GET' })
  return toStreamRun(expectRecord(data, '流作业运行详情'))
}

export async function getDlq(status = 'ALL', limit = 100): Promise<LimitedArchiveList<DlqArchive>> {
  const data = await request<unknown>({ url: '/quant/bigdata/stream/dlq', method: 'GET', params: { status, limit } })
  return toLimitedList(data, 'DLQ 档案', toDlq)
}

export async function getSnapshots(limit = 100): Promise<LimitedArchiveList<SnapshotArchive>> {
  const data = await request<unknown>({ url: '/quant/bigdata/snapshots', method: 'GET', params: { limit } })
  return toLimitedList(data, '数据快照', toSnapshot)
}

export async function getSnapshotDetail(snapshotId: string): Promise<SnapshotDetailArchive> {
  const data = await request<unknown>({ url: `/quant/bigdata/snapshots/${encodeURIComponent(snapshotId)}`, method: 'GET' })
  const record = expectRecord(data, '快照详情')
  return {
    ...toSnapshot(record),
    lineage: expectRecordArray(readField(record, 'lineage') ?? [], '快照血缘').map((row) => ({
      lineageId: readString(row, 'lineageId'), sourceType: readString(row, 'sourceType'),
      sourceId: readString(row, 'sourceId'), targetType: readString(row, 'targetType'),
      targetId: readString(row, 'targetId'), relation: readString(row, 'relation'),
      jobCode: readString(row, 'jobCode'), runId: readString(row, 'runId'), createdAt: readString(row, 'createdAt'),
    })),
    sourceRefs: sourceReferences(readField(record, 'sourceRefsJson')),
  }
}

export async function getQuality(limit = 100): Promise<LimitedArchiveList<QualityArchive>> {
  const data = await request<unknown>({ url: '/quant/bigdata/quality', method: 'GET', params: { limit } })
  return toLimitedList(data, '质量结果', toQuality)
}

export async function getPipelineRuns(limit = 100): Promise<LimitedArchiveList<PipelineArchive>> {
  const data = await request<unknown>({ url: '/quant/bigdata/pipeline-runs', method: 'GET', params: { limit } })
  return toLimitedList(data, 'pipeline 账本', toPipeline)
}

export async function getPipelineRunDetail(runId: string): Promise<PipelineDetailArchive> {
  const data = await request<unknown>({ url: `/quant/bigdata/pipeline-runs/${encodeURIComponent(runId)}`, method: 'GET' })
  const record = expectRecord(data, 'pipeline 运行详情')
  return {
    ...toPipeline(record),
    attempts: expectRecordArray(readField(record, 'attempts') ?? [], 'pipeline attempts').map((row) => {
      const metrics = readField(row, 'metrics')
      return {
        attemptId: readString(row, 'attemptId'), runId: readString(row, 'runId'),
        attempt: readNumber(row, 'attempt'), status: readString(row, 'status'),
        startedAt: readString(row, 'startedAt'), finishedAt: readString(row, 'finishedAt'),
        dataCutoff: readString(row, 'dataCutoff'), outputSnapshotId: readString(row, 'outputSnapshotId'),
        errorCode: readString(row, 'errorCode'), errorMsg: readString(row, 'errorMsg'),
        triggeredBy: readString(row, 'triggeredBy'),
        metrics: metrics && typeof metrics === 'object' && !Array.isArray(metrics) ? metrics as Record<string, unknown> : {},
      }
    }),
  }
}

export async function getBigDataArchive(): Promise<BigDataArchive> {
  const [jobs, runs, dlq, snapshots, quality, pipelines] = await Promise.all([
    getStreamJobs(), getStreamRuns(), getDlq(), getSnapshots(), getQuality(), getPipelineRuns(),
  ])
  return { jobs, runs, dlq, snapshots, quality, pipelines }
}

function toRole(record: UnknownRecord): SystemRoleArchive {
  return {
    id: readNumber(record, 'id'), roleCode: readString(record, 'roleCode'),
    roleName: readString(record, 'roleName'), remark: readString(record, 'remark'),
    status: readNumber(record, 'status'), userCount: readNumber(record, 'userCount'),
    permissionIds: numberList(readField(record, 'permissionIds')), createTime: readString(record, 'createTime'),
  }
}

export async function getRoles(): Promise<SystemRoleArchive[]> {
  const data = await request<unknown>({ url: '/rbac/roles', method: 'GET' })
  return expectRecordArray(data, '角色列表').map(toRole)
}

export async function getPermissions(): Promise<SystemPermissionArchive[]> {
  const data = await request<unknown>({ url: '/rbac/permissions', method: 'GET' })
  return expectRecordArray(data, '权限清单').map((record) => ({
    id: readNumber(record, 'id'), permCode: readString(record, 'permCode'),
    permName: readString(record, 'permName'), permType: readString(record, 'permType'),
    parentCode: readString(record, 'parentCode'), path: readString(record, 'path'),
    sort: readNumber(record, 'sort'), status: readNumber(record, 'status'),
  }))
}

export async function getUserRoleIds(userId: number): Promise<number[]> {
  const data = await request<unknown>({ url: `/rbac/users/${userId}/roles`, method: 'GET' })
  return Array.isArray(data) ? numberList(data) : []
}

export async function getUsersArchive(): Promise<UsersArchive> {
  const [userData, roles, identityData] = await Promise.all([
    request<unknown>({ url: '/user/getList', method: 'GET' }),
    getRoles(),
    request<unknown>({ url: '/rbac/me', method: 'GET' }),
  ])
  const identity = expectRecord(identityData, '当前身份')
  const currentUsername = readString(identity, 'username')
  const currentUserId = readNumber(identity, 'userId')
  const users = expectRecordArray(userData, '用户列表').map((record) => {
    const rawId = readField(record, 'id')
    const numericId = rawId === undefined || rawId === null || rawId === '' ? null : Number(rawId)
    const parsedId = numericId !== null && Number.isFinite(numericId) ? numericId : null
    const username = readString(record, 'username')
    return {
      id: parsedId === null && username === currentUsername && currentUserId > 0 ? currentUserId : parsedId,
      username, status: readNumber(record, 'status'),
      registrationDate: readString(record, 'registrationDate'), lastLoginDate: readString(record, 'lastLoginDate'),
      roleIds: [] as number[], roleError: '',
    }
  })
  await Promise.all(users.map(async (user) => {
    if (user.id === null) {
      user.roleError = '接口未提供用户 ID，无法读取角色关系'
      return
    }
    try {
      user.roleIds = await getUserRoleIds(user.id)
    } catch (reason) {
      user.roleError = getErrorMessage(reason)
    }
  }))
  return {
    users, roles, currentUsername,
    currentRoles: Array.isArray(identity.roles) ? identity.roles.map(String) : [],
  }
}

export async function getRolesArchive(): Promise<RolesArchive> {
  const [roles, permissions] = await Promise.all([getRoles(), getPermissions()])
  return { roles, permissions }
}

export async function getDictionaryArchive(): Promise<DictionaryArchive> {
  const [subjectData, dimensionData, instrumentData, accountData] = await Promise.all([
    request<unknown>({ url: '/subject/list', method: 'GET' }),
    request<unknown>({ url: '/aux/dimensions', method: 'GET' }),
    request<unknown>({ url: '/trade/instruments', method: 'GET' }),
    request<unknown>({ url: '/trade/accounts', method: 'GET' }),
  ])
  return {
    subjects: expectRecordArray(subjectData, '科目字典').map((record) => ({
      code: readString(record, 'subjectCode', 'subject_code'), name: readString(record, 'subjectName', 'subject_name'),
      category: readString(record, 'category'), balanceDirection: readString(record, 'balanceDirection', 'balance_direction'),
    })),
    dimensions: expectRecordArray(dimensionData, '辅助核算字典').map((record) => ({
      code: readString(record, 'dimensionCode', 'dimension_code'), name: readString(record, 'dimensionName', 'dimension_name'),
      values: expectRecordArray(readField(record, 'values') ?? [], '辅助核算值').map((value) => ({
        code: readString(value, 'valueCode', 'value_code'), name: readString(value, 'valueName', 'value_name'),
      })),
    })),
    instruments: expectRecordArray(instrumentData, '标的字典').map((record) => ({
      code: readString(record, 'code', 'instrumentCode', 'instrument_code'),
      name: readString(record, 'name', 'instrumentName', 'instrument_name'),
    })),
    accounts: expectRecordArray(accountData, '模拟账户').map((record) => ({
      accountId: readString(record, 'accountId', 'account_id'),
      name: readString(record, 'name', 'accountName', 'account_name'),
      cashTotal: readAmount(record, 'cashTotal', 'cash_total'),
      cashAvailable: readAmount(record, 'cashAvailable', 'cash_available'),
    })),
  }
}
