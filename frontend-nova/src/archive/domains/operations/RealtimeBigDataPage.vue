<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDetailItem, ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import {
  ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage,
  ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId,
} from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber } from '@/utils/format'

import {
  getBigDataArchive, getPipelineRunDetail, getSnapshotDetail, getStreamRunDetail,
} from './api'
import type {
  DlqArchive, PipelineArchive, PipelineAttemptArchive, QualityArchive, SnapshotArchive,
  SnapshotLineageArchive, StreamRunArchive,
} from './api'
import {
  archiveStatusLabel, datasetLabel, dlqReasonLabel, isTestEvidence, jobPurpose, lineageRelationLabel,
  metricLabel, qualityRuleLabel, runModeLabel, snapshotTypeLabel, stageLabel,
} from './labels'

defineProps<ArchiveModuleProps>()

type BigDataTab = 'streams' | 'dlq' | 'snapshots' | 'quality' | 'pipelines'

const state = useRequest(getBigDataArchive)
const streamDetailState = useRequest(getStreamRunDetail)
const snapshotDetailState = useRequest(getSnapshotDetail)
const pipelineDetailState = useRequest(getPipelineRunDetail)
const activeTab = ref<BigDataTab>('streams')
const selectedRunId = ref('')
const selectedSnapshotId = ref('')
const selectedPipelineRunId = ref('')

const data = computed(() => state.data.value)
const liveJobs = computed(() => data.value?.jobs.filter((job) => job.runMode === 'LIVE') ?? [])
const runningLiveJobs = computed(() => liveJobs.value.filter((job) => job.status === 'RUNNING' && !job.stale))
const replayRuns = computed(() => data.value?.runs.items.filter((run) => run.runMode === 'REPLAY') ?? [])
const testDlqCount = computed(() => data.value?.dlq.items.filter((item) => isTestEvidence(item.eventId, item.ingestRunId)).length ?? 0)
const openBusinessDlqCount = computed(() => data.value?.dlq.items.filter((item) => item.status === 'OPEN' && !isTestEvidence(item.eventId, item.ingestRunId)).length ?? 0)
const latestSnapshot = computed(() => data.value?.snapshots.items[0])
const streamDetail = computed(() => streamDetailState.data.value?.runId === selectedRunId.value ? streamDetailState.data.value : undefined)
const snapshotDetail = computed(() => snapshotDetailState.data.value?.snapshotId === selectedSnapshotId.value ? snapshotDetailState.data.value : undefined)
const pipelineDetail = computed(() => pipelineDetailState.data.value?.runId === selectedPipelineRunId.value ? pipelineDetailState.data.value : undefined)

const streamColumns: ArchiveRecordColumn<StreamRunArchive>[] = [
  { key: 'purpose', label: '作业用途', width: '27%' },
  { key: 'runMode', label: '运行模式', width: '18%' },
  { key: 'status', label: '状态', align: 'center' },
  { key: 'heartbeatAt', label: '最近心跳', value: (row) => formatDateTime(row.heartbeatAt) },
  { key: 'counts', label: '输入 / 输出 / DLQ', align: 'right' },
  { key: 'action', label: '档案', align: 'center' },
]

const dlqColumns: ArchiveRecordColumn<DlqArchive>[] = [
  { key: 'reason', label: '拒绝原因', width: '35%' },
  { key: 'topic', label: '主题' },
  { key: 'firstSeenAt', label: '首次发现', value: (row) => formatDateTime(row.firstSeenAt) },
  { key: 'lastSeenAt', label: '最近出现', value: (row) => formatDateTime(row.lastSeenAt) },
  { key: 'status', label: '状态', align: 'center' },
]

const snapshotColumns: ArchiveRecordColumn<SnapshotArchive>[] = [
  { key: 'type', label: '快照类型', width: '30%' },
  { key: 'targetDate', label: '目标日期' },
  { key: 'rowCount', label: '记录行数', align: 'right', value: (row) => formatNumber(row.rowCount, 0) },
  { key: 'qualityStatus', label: '质量', align: 'center' },
  { key: 'status', label: '快照状态', align: 'center' },
  { key: 'action', label: '血缘', align: 'center' },
]

const qualityColumns: ArchiveRecordColumn<QualityArchive>[] = [
  { key: 'dataset', label: '数据集', width: '22%' },
  { key: 'rule', label: '质量规则', width: '27%' },
  { key: 'targetDate', label: '目标日期' },
  { key: 'severity', label: '严重度', align: 'center' },
  { key: 'status', label: '结果', align: 'center' },
  { key: 'counts', label: '检查 / 失败', align: 'right' },
  { key: 'asOf', label: '数据时点', value: (row) => formatDateTime(row.asOf) },
]

const pipelineColumns: ArchiveRecordColumn<PipelineArchive>[] = [
  { key: 'stage', label: '处理阶段', width: '32%' },
  { key: 'tradeDate', label: '业务日期' },
  { key: 'runMode', label: '运行模式' },
  { key: 'status', label: '状态', align: 'center' },
  { key: 'attempt', label: '当前尝试', align: 'right' },
  { key: 'dataCutoff', label: '数据截止', value: (row) => formatDateTime(row.dataCutoff) },
  { key: 'action', label: 'Attempts', align: 'center' },
]

const lineageColumns: ArchiveRecordColumn<SnapshotLineageArchive>[] = [
  { key: 'source', label: '来源档案', width: '40%' },
  { key: 'relation', label: '血缘关系' },
  { key: 'jobCode', label: '处理作业' },
  { key: 'createdAt', label: '记录时间', value: (row) => formatDateTime(row.createdAt) },
]

const attemptColumns: ArchiveRecordColumn<PipelineAttemptArchive>[] = [
  { key: 'attempt', label: '尝试', align: 'center' },
  { key: 'status', label: '状态', align: 'center' },
  { key: 'startedAt', label: '开始时间', value: (row) => formatDateTime(row.startedAt) },
  { key: 'finishedAt', label: '结束时间', value: (row) => formatDateTime(row.finishedAt) },
  { key: 'metrics', label: '本次运行事实', width: '38%' },
  { key: 'error', label: '错误说明' },
]

const streamDetailItems = computed<ArchiveDetailItem[]>(() => {
  const detail = streamDetail.value
  if (!detail) return []
  return [
    { label: '检查点', value: detail.checkpointNo === null ? '--' : `第 ${detail.checkpointNo} 次` },
    { label: '检查点时间', value: formatDateTime(detail.checkpointAt) },
    { label: '事件水位', value: formatDateTime(detail.watermarkAt) },
    { label: '开始时间', value: formatDateTime(detail.startedAt) },
    { label: '结束时间', value: formatDateTime(detail.finishedAt) },
    { label: '触发人', value: detail.triggeredBy || '--' },
    { label: '输入 / 输出', value: `${formatNumber(detail.inputCount, 0)} / ${formatNumber(detail.outputCount, 0)}` },
    { label: '重复 / 迟到 / DLQ', value: `${detail.duplicateCount} / ${detail.lateCount} / ${detail.dlqCount}` },
    { label: '错误说明', value: detail.errorMsg || detail.errorCode || '无错误记录' },
    { label: '输入起始位点', value: detail.inputFromOffsets || '--', mono: true },
    { label: '输入结束位点', value: detail.inputToOffsets || '--', mono: true },
    { label: '已提交位点', value: detail.committedOffsets || '--', mono: true },
  ]
})

const snapshotDetailItems = computed<ArchiveDetailItem[]>(() => {
  const detail = snapshotDetail.value
  if (!detail) return []
  return [
    { label: '快照类型', value: snapshotTypeLabel(detail.snapshotType) },
    { label: '目标日期', value: detail.targetDate || '--' },
    { label: '数据时点', value: formatDateTime(detail.asOf) },
    { label: '记录行数', value: formatNumber(detail.rowCount, 0) },
    { label: '创建人', value: detail.createdBy || '--' },
    { label: '创建时间', value: formatDateTime(detail.createdAt) },
  ]
})

const pipelineDetailItems = computed<ArchiveDetailItem[]>(() => {
  const detail = pipelineDetail.value
  if (!detail) return []
  return [
    { label: '处理阶段', value: stageLabel(detail.stage).name },
    { label: '业务日期', value: detail.tradeDate || '--' },
    { label: '运行模式', value: runModeLabel(detail.runMode) },
    { label: '当前尝试', value: `第 ${detail.attempt} 次` },
    { label: '数据截止', value: formatDateTime(detail.dataCutoff) },
    { label: '触发人', value: detail.triggeredBy || '--' },
  ]
})

function streamStatus(row: StreamRunArchive): string {
  return row.stale ? 'STALE' : row.status
}

function isTestDlq(row: DlqArchive): boolean {
  return isTestEvidence(row.eventId, row.ingestRunId)
}

function openStream(row: StreamRunArchive): void {
  if (!row.runId) return
  selectedRunId.value = row.runId
  streamDetailState.reset()
  void streamDetailState.execute(row.runId)
}

function openSnapshot(row: SnapshotArchive): void {
  if (!row.snapshotId) return
  selectedSnapshotId.value = row.snapshotId
  snapshotDetailState.reset()
  void snapshotDetailState.execute(row.snapshotId)
}

function openPipeline(row: PipelineArchive): void {
  if (!row.runId) return
  selectedPipelineRunId.value = row.runId
  pipelineDetailState.reset()
  void pipelineDetailState.execute(row.runId)
}

function metricItems(metrics: Record<string, unknown>): Array<{ key: string; label: string; value: string }> {
  return Object.entries(metrics).flatMap(([key, raw]) => {
    if (raw === undefined || raw === null || typeof raw === 'object') return []
    const value = typeof raw === 'boolean' ? (raw ? '是' : '否') : typeof raw === 'number' ? formatNumber(raw, 2) : String(raw)
    return [{ key, label: metricLabel(key), value }]
  })
}

function load(): void {
  void state.execute()
}

onMounted(load)
</script>

<template>
  <div class="operations-module" data-testid="archive-domain-module" data-module-id="realtime-bigdata">
    <ArchiveModulePage title="数据底座运行状态" kicker="OPERATIONS / DATA FOUNDATION" description="以作业用途、业务日期、质量与处理阶段阅读实时和日终档案；所有运行事实来自网关只读接口。">
      <template #actions><button class="archive-button archive-button--primary" type="button" :disabled="state.loading.value" @click="load">{{ state.loading.value ? '正在读取' : '刷新运行档案' }} ↻</button></template>

      <ArchiveDataState :loading="state.loading.value && !data" :error="state.error.value" @retry="load">
        <div v-if="data" class="operations-stack">
          <p class="operations-notice">LIVE 与 REPLAY 分栏标识。DLQ 中识别出的测试记录只标记为测试证据，不计入当前返回的业务异常数量；各列表显示真实返回条数与接口 total。</p>
          <ArchiveMetricGrid>
            <ArchiveMetric label="健康 LIVE 作业" code="LIVE" :value="`${runningLiveJobs.length} / ${liveJobs.length}`" :tone="runningLiveJobs.length === liveJobs.length && liveJobs.length > 0 ? 'success' : 'warning'" hint="按各 jobCode 最新 attempt 统计" />
            <ArchiveMetric label="REPLAY 运行档案" code="REPLAY" :value="replayRuns.length" tone="info" :hint="`当前返回 ${data.runs.items.length} / ${data.runs.total} 条运行记录`" />
            <ArchiveMetric label="当前返回业务 DLQ" code="OPEN" :value="openBusinessDlqCount" :tone="openBusinessDlqCount ? 'danger' : 'success'" :hint="`另有 ${testDlqCount} 条测试记录 · 接口 total ${data.dlq.total}`" />
            <ArchiveMetric label="最新快照质量" code="SNAPSHOT" :tone="latestSnapshot?.qualityStatus === 'PASS' ? 'success' : latestSnapshot ? 'warning' : 'neutral'" :hint="latestSnapshot ? `${snapshotTypeLabel(latestSnapshot.snapshotType)} · ${latestSnapshot.targetDate}` : '暂无快照'">
              <ArchiveStatus :status="latestSnapshot?.qualityStatus || 'EMPTY'" :label="latestSnapshot ? archiveStatusLabel(latestSnapshot.qualityStatus) : '暂无快照'" />
            </ArchiveMetric>
          </ArchiveMetricGrid>

          <nav class="operations-tabs" aria-label="数据底座档案分类">
            <button type="button" :class="{ 'is-active': activeTab === 'streams' }" @click="activeTab = 'streams'">流作业 <span>{{ data.jobs.length + data.runs.items.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'dlq' }" @click="activeTab = 'dlq'">异常事件 / DLQ <span>{{ data.dlq.items.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'snapshots' }" @click="activeTab = 'snapshots'">数据快照 <span>{{ data.snapshots.items.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'quality' }" @click="activeTab = 'quality'">质量结果 <span>{{ data.quality.items.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'pipelines' }" @click="activeTab = 'pipelines'">Pipeline 账本 <span>{{ data.pipelines.items.length }}</span></button>
          </nav>

          <template v-if="activeTab === 'streams'">
            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">LATEST ATTEMPT BY JOB</span><h2>各流作业最新状态</h2><p>作业用途优先，LIVE / REPLAY 与心跳状态分开呈现。</p></div><small class="operations-count">{{ data.jobs.length }} 个作业</small></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="data.jobs.length === 0" empty-text="当前没有流作业运行记录">
                  <ArchiveRecordTable :rows="data.jobs" :columns="streamColumns" row-key="runId" @row-click="openStream">
                    <template #cell-purpose="{ row }"><button class="operations-primary-link" type="button" @click.stop="openStream(row)"><strong>{{ jobPurpose(row.jobCode).name }}</strong><span>{{ jobPurpose(row.jobCode).description }}</span><small>{{ row.jobCode }} · {{ row.jobVersion || '版本未提供' }}</small></button></template>
                    <template #cell-runMode="{ row }"><span class="operations-mode" :class="`is-${row.runMode.toLowerCase()}`">{{ runModeLabel(row.runMode) }}</span><small class="operations-secondary">第 {{ row.attempt }} 次尝试</small></template>
                    <template #cell-status="{ row }"><ArchiveStatus :status="streamStatus(row)" :label="archiveStatusLabel(streamStatus(row))" /></template>
                    <template #cell-counts="{ row }">{{ formatNumber(row.inputCount, 0) }} / {{ formatNumber(row.outputCount, 0) }} / {{ row.dlqCount }}</template>
                    <template #cell-action="{ row }"><button class="archive-button operations-table-action" type="button" @click.stop="openStream(row)">运行详情</button></template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">STREAM ATTEMPT LEDGER</span><h2>流作业运行尝试</h2><p>保留历史 LIVE 与 REPLAY 运行，不把重放记录当作实时业务处理。</p></div><small class="operations-count">当前 {{ data.runs.items.length }} / 共 {{ data.runs.total }} 条</small></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="data.runs.items.length === 0" empty-text="当前没有流作业尝试记录">
                  <ArchiveRecordTable :rows="data.runs.items" :columns="streamColumns" row-key="runId" @row-click="openStream">
                    <template #cell-purpose="{ row }"><button class="operations-primary-link" type="button" @click.stop="openStream(row)"><strong>{{ jobPurpose(row.jobCode).name }}</strong><span>{{ jobPurpose(row.jobCode).description }}</span><small>{{ row.jobCode }}</small></button></template>
                    <template #cell-runMode="{ row }"><span class="operations-mode" :class="`is-${row.runMode.toLowerCase()}`">{{ runModeLabel(row.runMode) }}</span><small class="operations-secondary">第 {{ row.attempt }} 次尝试</small></template>
                    <template #cell-status="{ row }"><ArchiveStatus :status="streamStatus(row)" :label="archiveStatusLabel(streamStatus(row))" /></template>
                    <template #cell-counts="{ row }">{{ formatNumber(row.inputCount, 0) }} / {{ formatNumber(row.outputCount, 0) }} / {{ row.dlqCount }}</template>
                    <template #cell-action="{ row }"><button class="archive-button operations-table-action" type="button" @click.stop="openStream(row)">运行详情</button></template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section v-if="selectedRunId" class="operations-detail" data-testid="stream-run-detail">
              <header class="operations-detail__header"><div><span class="archive-eyebrow">STREAM RUN DOSSIER</span><h2>{{ streamDetail ? jobPurpose(streamDetail.jobCode).name : '流作业运行详情' }}</h2><p v-if="streamDetail">{{ runModeLabel(streamDetail.runMode) }} · 第 {{ streamDetail.attempt }} 次尝试</p></div><button class="archive-button" type="button" @click="selectedRunId = ''; streamDetailState.reset()">关闭详情</button></header>
              <ArchiveDataState :loading="streamDetailState.loading.value" :error="streamDetailState.error.value" :empty="!streamDetail && !streamDetailState.loading.value && !streamDetailState.error.value" empty-text="未找到该运行详情" @retry="streamDetailState.execute(selectedRunId)">
                <template v-if="streamDetail">
                  <ArchiveDetailGrid :items="streamDetailItems" :columns="3" />
                  <div class="operations-technical-list"><ArchiveTechnicalId label="运行 ID" :value="streamDetail.runId" /><ArchiveTechnicalId v-if="streamDetail.flinkJobId" label="Flink Job ID" :value="streamDetail.flinkJobId" /><ArchiveTechnicalId v-if="streamDetail.replayOfRunId" label="重放来源" :value="streamDetail.replayOfRunId" /></div>
                </template>
              </ArchiveDataState>
            </section>
          </template>

          <section v-else-if="activeTab === 'dlq'" class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">DEAD LETTER EVIDENCE</span><h2>异常事件与拒绝原因</h2><p>先读原因、主题和发生时间；事件与运行标识收在次要技术详情中。</p></div><small class="operations-count">当前 {{ data.dlq.items.length }} / 共 {{ data.dlq.total }} 条</small></header>
            <div class="archive-panel__body">
              <ArchiveDataState :empty="data.dlq.items.length === 0" empty-text="当前没有 DLQ 记录">
                <ArchiveRecordTable :rows="data.dlq.items" :columns="dlqColumns" row-key="dlqId" expandable>
                  <template #cell-reason="{ row }"><div class="operations-record-primary"><div class="operations-inline"><strong>{{ dlqReasonLabel(row.reasonCode) }}</strong><span v-if="isTestDlq(row)" class="operations-test-badge">测试数据</span></div><span>{{ row.reasonDetail || row.reasonCode || '接口未提供原因说明' }}</span><small v-if="isTestDlq(row)">仅作验收测试证据，不代表业务异常</small><small v-else>{{ row.reasonCode }}</small></div></template>
                  <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="archiveStatusLabel(row.status)" /></template>
                  <template #detail="{ row }"><ArchiveDetailGrid :columns="3" :items="[
                    { label: 'Topic', value: row.topic || '--' },
                    { label: '分区 / Offset', value: `${row.partitionNo ?? '--'} / ${row.kafkaOffset ?? '--'}` },
                    { label: '解决时间', value: formatDateTime(row.resolvedAt) },
                    { label: '解决人', value: row.resolvedBy || '--' },
                    { label: '解决说明', value: row.resolveReason || '--' },
                    { label: '证据属性', value: isTestDlq(row) ? '测试数据' : '业务事件' },
                  ]" /><div class="operations-technical-list"><ArchiveTechnicalId label="事件 ID" :value="row.eventId" /><ArchiveTechnicalId label="接入运行 ID" :value="row.ingestRunId" /><ArchiveTechnicalId label="DLQ ID" :value="row.dlqId" /></div></template>
                </ArchiveRecordTable>
              </ArchiveDataState>
            </div>
          </section>

          <template v-else-if="activeTab === 'snapshots'">
            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">SNAPSHOT MANIFEST</span><h2>业务数据快照</h2><p>按快照类型、目标日期和质量阅读，校验值与快照编号仅在详情展示。</p></div><small class="operations-count">当前 {{ data.snapshots.items.length }} / 共 {{ data.snapshots.total }} 条</small></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="data.snapshots.items.length === 0" empty-text="当前没有数据快照">
                  <ArchiveRecordTable :rows="data.snapshots.items" :columns="snapshotColumns" row-key="snapshotId" @row-click="openSnapshot">
                    <template #cell-type="{ row }"><button class="operations-primary-link" type="button" @click.stop="openSnapshot(row)"><strong>{{ snapshotTypeLabel(row.snapshotType) }}</strong><span>{{ row.snapshotType }}</span></button></template>
                    <template #cell-qualityStatus="{ row }"><ArchiveStatus :status="row.qualityStatus" :label="archiveStatusLabel(row.qualityStatus)" /></template>
                    <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="archiveStatusLabel(row.status)" /></template>
                    <template #cell-action="{ row }"><button class="archive-button operations-table-action" type="button" @click.stop="openSnapshot(row)">查看血缘</button></template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section v-if="selectedSnapshotId" class="operations-detail" data-testid="snapshot-detail">
              <header class="operations-detail__header"><div><span class="archive-eyebrow">SNAPSHOT & LINEAGE</span><h2>{{ snapshotDetail ? snapshotTypeLabel(snapshotDetail.snapshotType) : '快照详情' }}</h2><p v-if="snapshotDetail">{{ snapshotDetail.targetDate }} · {{ archiveStatusLabel(snapshotDetail.qualityStatus) }}</p></div><button class="archive-button" type="button" @click="selectedSnapshotId = ''; snapshotDetailState.reset()">关闭详情</button></header>
              <ArchiveDataState :loading="snapshotDetailState.loading.value" :error="snapshotDetailState.error.value" :empty="!snapshotDetail && !snapshotDetailState.loading.value && !snapshotDetailState.error.value" empty-text="未找到该快照详情" @retry="snapshotDetailState.execute(selectedSnapshotId)">
                <template v-if="snapshotDetail">
                  <ArchiveDetailGrid :items="snapshotDetailItems" :columns="3" />
                  <div class="operations-technical-list"><ArchiveTechnicalId label="快照 ID" :value="snapshotDetail.snapshotId" /><ArchiveTechnicalId v-if="snapshotDetail.runId" label="生成运行 ID" :value="snapshotDetail.runId" /><ArchiveTechnicalId label="Checksum" :value="snapshotDetail.checksum" /></div>
                  <div v-if="snapshotDetail.sourceRefs.length" class="operations-source-refs"><h3>来源引用</h3><ul><li v-for="reference in snapshotDetail.sourceRefs" :key="reference">{{ reference }}</li></ul></div>
                  <h3 class="operations-subheading">血缘关系 <span>{{ snapshotDetail.lineage.length }} 条</span></h3>
                  <ArchiveDataState :empty="snapshotDetail.lineage.length === 0" empty-text="该快照没有血缘记录">
                    <ArchiveRecordTable :rows="snapshotDetail.lineage" :columns="lineageColumns" row-key="lineageId">
                      <template #cell-source="{ row }"><div class="operations-record-primary"><strong>{{ row.sourceType || '来源记录' }}</strong><span>{{ row.sourceId || '--' }}</span></div></template>
                      <template #cell-relation="{ row }">{{ lineageRelationLabel(row.relation) }}</template>
                      <template #cell-jobCode="{ row }">{{ jobPurpose(row.jobCode).name }}<small class="operations-secondary">{{ row.jobCode || '--' }}</small></template>
                    </ArchiveRecordTable>
                  </ArchiveDataState>
                </template>
              </ArchiveDataState>
            </section>
          </template>

          <section v-else-if="activeTab === 'quality'" class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">QUALITY RULE EVIDENCE</span><h2>数据质量检查结果</h2><p>规则含义、检查详情和失败数量共同解释质量状态。</p></div><small class="operations-count">当前 {{ data.quality.items.length }} / 共 {{ data.quality.total }} 条</small></header>
            <div class="archive-panel__body">
              <ArchiveDataState :empty="data.quality.items.length === 0" empty-text="当前没有质量检查结果">
                <ArchiveRecordTable :rows="data.quality.items" :columns="qualityColumns" row-key="resultId" expandable>
                  <template #cell-dataset="{ row }"><div class="operations-record-primary"><strong>{{ datasetLabel(row.dataset) }}</strong><span>{{ row.dataset }}</span></div></template>
                  <template #cell-rule="{ row }"><div class="operations-record-primary"><strong>{{ qualityRuleLabel(row.ruleCode) }}</strong><span>{{ row.scope || '未提供检查范围' }}</span></div></template>
                  <template #cell-severity="{ row }"><ArchiveStatus :status="row.severity" :label="archiveStatusLabel(row.severity)" /></template>
                  <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="archiveStatusLabel(row.status)" /></template>
                  <template #cell-counts="{ row }">{{ formatNumber(row.checkedCount, 0) }} / {{ formatNumber(row.failedCount, 0) }}</template>
                  <template #detail="{ row }"><ArchiveDetailGrid :columns="2" :items="[{ label: '检查详情', value: row.detail || '接口未提供检查说明' }, { label: '规则代码', value: row.ruleCode || '--', mono: true }]" /><div class="operations-technical-list"><ArchiveTechnicalId label="质量结果 ID" :value="row.resultId" /><ArchiveTechnicalId label="运行 ID" :value="row.runId" /></div></template>
                </ArchiveRecordTable>
              </ArchiveDataState>
            </div>
          </section>

          <template v-else>
            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">PIPELINE STAGE LEDGER</span><h2>数据处理阶段账本</h2><p>按处理阶段和业务日期阅读，每次 attempt 的状态与时间可继续展开。</p></div><small class="operations-count">当前 {{ data.pipelines.items.length }} / 共 {{ data.pipelines.total }} 条</small></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="data.pipelines.items.length === 0" empty-text="当前没有 pipeline 运行记录">
                  <ArchiveRecordTable :rows="data.pipelines.items" :columns="pipelineColumns" row-key="runId" @row-click="openPipeline">
                    <template #cell-stage="{ row }"><button class="operations-primary-link" type="button" @click.stop="openPipeline(row)"><strong>{{ stageLabel(row.stage).name }}</strong><span>{{ stageLabel(row.stage).description }}</span><small>{{ row.pipelineDefinitionId }} · {{ row.stage }}</small></button></template>
                    <template #cell-runMode="{ row }">{{ runModeLabel(row.runMode) }}</template>
                    <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="archiveStatusLabel(row.status)" /></template>
                    <template #cell-attempt="{ row }">第 {{ row.attempt }} 次</template>
                    <template #cell-action="{ row }"><button class="archive-button operations-table-action" type="button" @click.stop="openPipeline(row)">查看尝试</button></template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section v-if="selectedPipelineRunId" class="operations-detail" data-testid="pipeline-detail">
              <header class="operations-detail__header"><div><span class="archive-eyebrow">PIPELINE ATTEMPTS</span><h2>{{ pipelineDetail ? stageLabel(pipelineDetail.stage).name : 'Pipeline 运行详情' }}</h2><p v-if="pipelineDetail">{{ pipelineDetail.tradeDate }} · {{ runModeLabel(pipelineDetail.runMode) }}</p></div><button class="archive-button" type="button" @click="selectedPipelineRunId = ''; pipelineDetailState.reset()">关闭详情</button></header>
              <ArchiveDataState :loading="pipelineDetailState.loading.value" :error="pipelineDetailState.error.value" :empty="!pipelineDetail && !pipelineDetailState.loading.value && !pipelineDetailState.error.value" empty-text="未找到该 pipeline 详情" @retry="pipelineDetailState.execute(selectedPipelineRunId)">
                <template v-if="pipelineDetail">
                  <ArchiveDetailGrid :items="pipelineDetailItems" :columns="3" />
                  <div class="operations-technical-list"><ArchiveTechnicalId label="运行 ID" :value="pipelineDetail.runId" /><ArchiveTechnicalId v-if="pipelineDetail.currentAttemptId" label="当前 Attempt ID" :value="pipelineDetail.currentAttemptId" /></div>
                  <h3 class="operations-subheading">运行尝试 <span>{{ pipelineDetail.attempts.length }} 次</span></h3>
                  <ArchiveDataState :empty="pipelineDetail.attempts.length === 0" empty-text="该逻辑运行还没有 attempt 记录">
                    <ArchiveRecordTable :rows="pipelineDetail.attempts" :columns="attemptColumns" row-key="attemptId">
                      <template #cell-attempt="{ row }">第 {{ row.attempt }} 次</template>
                      <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="archiveStatusLabel(row.status)" /></template>
                      <template #cell-metrics="{ row }"><div v-if="metricItems(row.metrics).length" class="operations-metric-list"><span v-for="metric in metricItems(row.metrics)" :key="metric.key"><small>{{ metric.label }}</small><strong>{{ metric.value }}</strong></span></div><span v-else class="operations-secondary">未提供可读指标</span></template>
                      <template #cell-error="{ row }"><span>{{ row.errorMsg || row.errorCode || '无错误记录' }}</span><ArchiveTechnicalId v-if="row.outputSnapshotId" label="输出快照" :value="row.outputSnapshotId" /></template>
                    </ArchiveRecordTable>
                  </ArchiveDataState>
                </template>
              </ArchiveDataState>
            </section>
          </template>
        </div>
      </ArchiveDataState>
    </ArchiveModulePage>
  </div>
</template>
