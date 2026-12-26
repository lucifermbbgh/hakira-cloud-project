<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted, ref } from 'vue'

import { getDlq, getPipelineRunDetail, getPipelineRuns, getQuality, getSnapshotDetail, getSnapshots, getStreamJobs, getStreamRuns } from '@/api/bigdata'
import type { PipelineRun, Snapshot } from '@/api/bigdata'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const REPORT_URL = 'https://github.com/lucifermbbgh/hakira-cloud-project/blob/release-202612-quantTrading/docs/test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md'
const activeTab = ref('overview')
const dlqStatus = ref('OPEN')
const snapshotType = ref('')
const snapshotDate = ref('')
const qualityDataset = ref('')
const qualityDate = ref('')
const pipelineDefinitionId = ref('')
const pipelineDate = ref('')
const lastLoadedAt = ref('')
const pipelineVisible = ref(false)
const snapshotVisible = ref(false)

const streamState = useRequest(async () => {
  const [jobs, running] = await Promise.all([getStreamJobs(), getStreamRuns({ status: 'RUNNING', limit: 100 })])
  return { jobs, running }
})
const dlqState = useRequest(getDlq)
const snapshotState = useRequest(getSnapshots)
const qualityState = useRequest(getQuality)
const pipelineState = useRequest(getPipelineRuns)
const pipelineDetailState = useRequest(getPipelineRunDetail)
const snapshotDetailState = useRequest(getSnapshotDetail)

const streamData = computed(() => streamState.data.value)
const live = computed(() => streamData.value?.running.items[0])
const dlqData = computed(() => dlqState.data.value)
const snapshotData = computed(() => snapshotState.data.value)
const qualityData = computed(() => qualityState.data.value)
const pipelineData = computed(() => pipelineState.data.value)
const pipelineDetail = computed(() => pipelineDetailState.data.value)
const snapshotDetail = computed(() => snapshotDetailState.data.value)
const latestSnapshot = computed(() => snapshotData.value?.items[0])
const latestPipeline = computed(() => pipelineData.value?.items[0])
const loading = computed(() => [streamState, dlqState, snapshotState, qualityState, pipelineState].some((state) => state.loading.value))

function ageText(value: string): string {
  if (!value) return '--'
  const seconds = Math.max(0, Math.floor((Date.now() - dayjs(value).valueOf()) / 1000))
  if (seconds < 60) return `${seconds} 秒前`
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟前`
  return `${Math.floor(seconds / 3600)} 小时前`
}
function json(value: unknown): string { return value === undefined || value === null || value === '' ? '--' : JSON.stringify(value, null, 2) }
function isTestEvent(eventId: string): boolean { return eventId.startsWith('TEST-') }
function showPipeline(row: PipelineRun): void { pipelineVisible.value = true; void pipelineDetailState.execute(row.runId) }
function showSnapshot(row: Snapshot): void { snapshotVisible.value = true; void snapshotDetailState.execute(row.snapshotId) }

async function load(): Promise<void> {
  if (loading.value) return
  await Promise.all([
    streamState.execute(),
    dlqState.execute({ status: dlqStatus.value, limit: 50 }),
    snapshotState.execute({ type: snapshotType.value || undefined, tradeDate: snapshotDate.value || undefined, limit: 20 }),
    qualityState.execute({ dataset: qualityDataset.value || undefined, targetDate: qualityDate.value || undefined, limit: 50 }),
    pipelineState.execute({ pipelineDefinitionId: pipelineDefinitionId.value || undefined, tradeDate: pipelineDate.value || undefined, limit: 20 }),
  ])
  lastLoadedAt.value = new Date().toISOString()
}
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="数据底座运行状态" description="B0 实时流处理、异常事件、数据快照、质量与日终账本 · 全部只读">
      <template #extra>
        <el-link :href="REPORT_URL" target="_blank" rel="noopener" type="primary">B0 验收报告</el-link>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </template>
    </PageHeader>
    <el-alert title="本页仅用于运行复核，不提供启动、回放、取消或处置写操作。DLQ 中可能包含验收测试事件，请以事件 ID 和证据区分。" type="info" :closable="false" class="page-notice" />

    <div class="metric-grid">
      <div class="metric-card"><div class="metric-card__label">LIVE 作业</div><div class="metric-card__value"><StatusTag :status="live?.status || 'UNKNOWN'" /></div><div class="metric-card__hint">{{ live?.jobCode || '当前没有 RUNNING 作业' }}</div></div>
      <div class="metric-card"><div class="metric-card__label">Checkpoint / 新鲜度</div><div class="metric-card__value">{{ live?.checkpointNo ?? '--' }}</div><div class="metric-card__hint">{{ live?.checkpointAt ? `${ageText(live.checkpointAt)} · ${live.stale ? '心跳滞后' : '心跳正常'}` : '暂无检查点' }}</div></div>
      <div class="metric-card"><div class="metric-card__label">OPEN DLQ</div><div class="metric-card__value">{{ dlqData?.total ?? '--' }}</div><div class="metric-card__hint">限量 50 条，含测试事件</div></div>
      <div class="metric-card"><div class="metric-card__label">最新快照质量</div><div class="metric-card__value"><StatusTag :status="latestSnapshot?.qualityStatus || 'UNKNOWN'" /></div><div class="metric-card__hint">{{ latestSnapshot ? `${latestSnapshot.status} · ${latestSnapshot.rowCount} 行` : '暂无快照' }}</div></div>
    </div>

    <div class="coverage-toolbar"><span class="text-muted">页面加载时间 {{ lastLoadedAt ? formatDateTime(lastLoadedAt) : '--' }} · 各列表使用真实 limit/total</span><span v-if="latestPipeline" class="text-muted">最近日终：{{ latestPipeline.status }} · attempt {{ latestPipeline.attempt }}</span></div>

    <el-tabs v-model="activeTab" class="bigdata-tabs">
      <el-tab-pane label="流作业与检查点" name="overview">
        <DataState :loading="streamState.loading.value && !streamData" :error="streamState.error.value" :empty="!streamData?.jobs.length && !streamState.loading.value" empty-text="暂无流作业运行记录" @retry="load">
          <template v-if="streamData">
            <el-card v-if="live" class="panel-card" shadow="never"><template #header><div class="panel-title">当前 LIVE <small>{{ live.runId }}</small></div></template>
              <el-descriptions :column="3" border>
                <el-descriptions-item label="作业">{{ live.jobCode }} · {{ live.jobVersion }}</el-descriptions-item><el-descriptions-item label="模式 / Attempt">{{ live.runMode }} / {{ live.attempt }}</el-descriptions-item><el-descriptions-item label="Flink Job ID"><span class="entry-id">{{ live.flinkJobId }}</span></el-descriptions-item>
                <el-descriptions-item label="Checkpoint No">{{ live.checkpointNo ?? '--' }}</el-descriptions-item><el-descriptions-item label="Checkpoint 时间">{{ formatDateTime(live.checkpointAt) }}（{{ ageText(live.checkpointAt) }}）</el-descriptions-item><el-descriptions-item label="心跳时间">{{ formatDateTime(live.heartbeatAt) }}（{{ ageText(live.heartbeatAt) }}）</el-descriptions-item>
                <el-descriptions-item label="开始时间">{{ formatDateTime(live.startedAt) }}</el-descriptions-item><el-descriptions-item label="Watermark">{{ live.watermarkAt ? formatDateTime(live.watermarkAt) : '--' }}</el-descriptions-item><el-descriptions-item label="Committed Offsets">{{ live.committedOffsets || '--' }}</el-descriptions-item>
              </el-descriptions>
            </el-card>
            <el-card v-else class="panel-card" shadow="never"><el-alert title="当前没有 RUNNING 的流作业，以下是各 jobCode 的最新 attempt。" type="warning" :closable="false" /></el-card>
            <el-card class="panel-card reconcile-panel" shadow="never"><template #header><div class="panel-title">各 jobCode 最新 attempt <small>不等同于 LIVE，状态以每行实际值为准</small></div></template>
              <el-table :data="streamData.jobs" border stripe row-key="runId">
                <el-table-column prop="jobCode" label="作业" min-width="190" /><el-table-column prop="runId" label="Run ID" min-width="205"><template #default="{ row }"><span class="entry-id">{{ row.runId }}</span></template></el-table-column><el-table-column label="模式 / Attempt" width="125"><template #default="{ row }">{{ row.runMode }} / {{ row.attempt }}</template></el-table-column><el-table-column label="状态" width="115"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column prop="checkpointNo" label="Checkpoint" width="110" align="right" /><el-table-column label="Checkpoint 时间" min-width="175"><template #default="{ row }">{{ row.checkpointAt ? formatDateTime(row.checkpointAt) : '--' }}</template></el-table-column><el-table-column label="输入 / 输出 / DLQ" min-width="140" align="right"><template #default="{ row }">{{ row.inputCount }} / {{ row.outputCount }} / {{ row.dlqCount }}</template></el-table-column><el-table-column label="滞后" width="85"><template #default="{ row }"><el-tag :type="row.stale ? 'danger' : 'success'">{{ row.stale ? '是' : '否' }}</el-tag></template></el-table-column><el-table-column label="错误" min-width="150"><template #default="{ row }">{{ row.errorCode || '--' }}</template></el-table-column>
              </el-table>
            </el-card>
          </template>
        </DataState>
      </el-tab-pane>

      <el-tab-pane label="异常事件 / DLQ" name="dlq">
        <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load"><el-form-item label="状态"><el-select v-model="dlqStatus" style="width: 160px"><el-option label="OPEN" value="OPEN" /><el-option label="RESOLVED" value="RESOLVED" /><el-option label="全部" value="ALL" /></el-select></el-form-item><el-form-item><el-button native-type="submit" type="primary">查询</el-button></el-form-item></el-form></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">异常事件 <small>真实 total {{ dlqData?.total ?? 0 }} · 当前 {{ dlqData?.items.length ?? 0 }} 条</small></div></template>
          <DataState :loading="dlqState.loading.value && !dlqData" :error="dlqState.error.value" :empty="!dlqData?.items.length && !dlqState.loading.value" empty-text="当前筛选下没有 DLQ 记录" @retry="load">
            <el-table :data="dlqData?.items ?? []" border stripe row-key="dlqId">
              <el-table-column prop="dlqId" label="DLQ" width="75" /><el-table-column label="事件" min-width="190"><template #default="{ row }"><div class="subject-cell"><span class="entry-id">{{ row.eventId }}</span><el-tag v-if="isTestEvent(row.eventId)" size="small" type="info">验收测试</el-tag></div></template></el-table-column><el-table-column prop="reasonCode" label="拒绝原因" min-width="170" /><el-table-column prop="reasonDetail" label="证据说明" min-width="300" show-overflow-tooltip /><el-table-column label="Topic / 分区 / Offset" min-width="190"><template #default="{ row }">{{ row.topic }} / {{ row.partitionNo }} / {{ row.kafkaOffset }}</template></el-table-column><el-table-column label="首次发现" min-width="170"><template #default="{ row }">{{ formatDateTime(row.firstSeenAt) }}</template></el-table-column><el-table-column label="状态" width="105"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column label="处置信息" min-width="150"><template #default="{ row }">{{ row.resolvedBy || '--' }}</template></el-table-column>
            </el-table>
          </DataState>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="快照与质量" name="snapshots">
        <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load"><el-form-item label="快照类型"><el-input v-model="snapshotType" clearable placeholder="如 STREAM_EVENT_DAILY" style="width: 210px" /></el-form-item><el-form-item label="目标日期"><el-date-picker v-model="snapshotDate" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item><el-form-item><el-button native-type="submit" type="primary">查询</el-button></el-form-item></el-form></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">数据快照 <small>asOf / checksum / 质量</small></div></template>
          <DataState :loading="snapshotState.loading.value && !snapshotData" :error="snapshotState.error.value" :empty="!snapshotData?.items.length && !snapshotState.loading.value" empty-text="当前筛选下没有数据快照" @retry="load">
            <el-table :data="snapshotData?.items ?? []" border stripe row-key="snapshotId">
              <el-table-column prop="snapshotId" label="快照 ID" min-width="265"><template #default="{ row }"><span class="entry-id">{{ row.snapshotId }}</span></template></el-table-column><el-table-column label="目标日 / asOf" min-width="185"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.targetDate }}</strong><span>{{ formatDateTime(row.asOf) }}</span></div></template></el-table-column><el-table-column prop="rowCount" label="行数" width="80" align="right" /><el-table-column prop="checksum" label="Checksum" min-width="230" show-overflow-tooltip><template #default="{ row }"><span class="entry-id">{{ row.checksum }}</span></template></el-table-column><el-table-column label="质量" width="95"><template #default="{ row }"><StatusTag :status="row.qualityStatus" /></template></el-table-column><el-table-column label="状态" width="110"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column label="操作" width="85" fixed="right"><template #default="{ row }"><el-button link type="primary" @click="showSnapshot(row)">血缘</el-button></template></el-table-column>
            </el-table>
          </DataState>
        </el-card>

        <el-card class="panel-card filter-card reconcile-panel" shadow="never"><el-form inline @submit.prevent="load"><el-form-item label="数据集"><el-input v-model="qualityDataset" clearable placeholder="如 STREAM_EVENT_DAILY" style="width: 210px" /></el-form-item><el-form-item label="目标日期"><el-date-picker v-model="qualityDate" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item><el-form-item><el-button native-type="submit" type="primary">查询</el-button></el-form-item></el-form></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">质量规则结果 <small>规则、严重度与检查计数</small></div></template>
          <DataState :loading="qualityState.loading.value && !qualityData" :error="qualityState.error.value" :empty="!qualityData?.items.length && !qualityState.loading.value" empty-text="当前筛选下没有质量结果" @retry="load">
            <el-table :data="qualityData?.items ?? []" border stripe row-key="resultId">
              <el-table-column prop="dataset" label="数据集" min-width="170" /><el-table-column prop="ruleCode" label="规则" min-width="220" /><el-table-column label="严重度" width="95"><template #default="{ row }"><StatusTag :status="row.severity" /></template></el-table-column><el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column label="检查 / 失败" width="110" align="right"><template #default="{ row }">{{ row.checkedCount }} / {{ row.failedCount }}</template></el-table-column><el-table-column prop="detail" label="检查详情" min-width="320" show-overflow-tooltip /><el-table-column label="asOf" min-width="175"><template #default="{ row }">{{ formatDateTime(row.asOf) }}</template></el-table-column>
            </el-table>
          </DataState>
        </el-card>
      </el-tab-pane>

      <el-tab-pane label="日终账本" name="pipeline">
        <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load"><el-form-item label="Pipeline"><el-input v-model="pipelineDefinitionId" clearable placeholder="如 P3_B0_DAILY_CLOSE" style="width: 210px" /></el-form-item><el-form-item label="交易日期"><el-date-picker v-model="pipelineDate" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item><el-form-item><el-button native-type="submit" type="primary">查询</el-button></el-form-item></el-form></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">日终 pipeline 账本 <small>真实 total {{ pipelineData?.total ?? 0 }}</small></div></template>
          <DataState :loading="pipelineState.loading.value && !pipelineData" :error="pipelineState.error.value" :empty="!pipelineData?.items.length && !pipelineState.loading.value" empty-text="当前筛选下没有日终运行记录" @retry="load">
            <el-table :data="pipelineData?.items ?? []" border stripe row-key="runId">
              <el-table-column prop="runId" label="Run ID" min-width="225"><template #default="{ row }"><span class="entry-id">{{ row.runId }}</span></template></el-table-column><el-table-column prop="pipelineDefinitionId" label="Pipeline" min-width="170" /><el-table-column prop="stage" label="阶段" min-width="160" /><el-table-column prop="tradeDate" label="交易日" width="115" /><el-table-column label="状态" width="105"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column prop="attempt" label="Attempt" width="90" align="right" /><el-table-column label="数据截止" min-width="175"><template #default="{ row }">{{ formatDateTime(row.dataCutoff) }}</template></el-table-column><el-table-column prop="triggeredBy" label="触发人" min-width="145" /><el-table-column label="操作" width="90" fixed="right"><template #default="{ row }"><el-button link type="primary" @click="showPipeline(row)">Attempts</el-button></template></el-table-column>
            </el-table>
          </DataState>
        </el-card>
      </el-tab-pane>
    </el-tabs>

    <el-drawer v-model="pipelineVisible" title="日终运行 Attempts" size="75%">
      <DataState :loading="pipelineDetailState.loading.value" :error="pipelineDetailState.error.value" :empty="!pipelineDetail && !pipelineDetailState.loading.value" @retry="pipelineDetail && pipelineDetailState.execute(pipelineDetail.runId)">
        <template v-if="pipelineDetail">
          <el-descriptions :column="2" border class="page-notice"><el-descriptions-item label="Run ID" :span="2"><span class="entry-id">{{ pipelineDetail.runId }}</span></el-descriptions-item><el-descriptions-item label="状态"><StatusTag :status="pipelineDetail.status" /></el-descriptions-item><el-descriptions-item label="当前 Attempt">{{ pipelineDetail.attempt }} / {{ pipelineDetail.currentAttemptId }}</el-descriptions-item><el-descriptions-item label="数据截止">{{ formatDateTime(pipelineDetail.dataCutoff) }}</el-descriptions-item><el-descriptions-item label="触发人">{{ pipelineDetail.triggeredBy }}</el-descriptions-item></el-descriptions>
          <el-table :data="pipelineDetail.attempts" border stripe row-key="attemptId">
            <el-table-column prop="attempt" label="#" width="60" /><el-table-column label="状态" width="105"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column label="开始时间" min-width="165"><template #default="{ row }">{{ formatDateTime(row.startedAt) }}</template></el-table-column><el-table-column label="结束时间" min-width="165"><template #default="{ row }">{{ formatDateTime(row.finishedAt) }}</template></el-table-column><el-table-column label="数据截止" min-width="165"><template #default="{ row }">{{ formatDateTime(row.dataCutoff) }}</template></el-table-column><el-table-column prop="outputSnapshotId" label="输出快照" min-width="240"><template #default="{ row }"><span class="entry-id">{{ row.outputSnapshotId || '--' }}</span></template></el-table-column><el-table-column label="复用快照" width="95"><template #default="{ row }">{{ row.metrics?.snapshotReused === true ? '是' : '否' }}</template></el-table-column><el-table-column label="耗时(ms)" width="100" align="right"><template #default="{ row }">{{ row.metrics?.durationMs ?? '--' }}</template></el-table-column><el-table-column label="错误" min-width="150"><template #default="{ row }">{{ row.errorCode || row.errorMsg || '--' }}</template></el-table-column>
          </el-table>
        </template>
      </DataState>
    </el-drawer>

    <el-drawer v-model="snapshotVisible" title="快照血缘与来源" size="65%">
      <DataState :loading="snapshotDetailState.loading.value" :error="snapshotDetailState.error.value" :empty="!snapshotDetail && !snapshotDetailState.loading.value" @retry="snapshotDetail && snapshotDetailState.execute(snapshotDetail.snapshotId)">
        <template v-if="snapshotDetail">
          <el-descriptions :column="2" border class="page-notice"><el-descriptions-item label="快照 ID" :span="2"><span class="entry-id">{{ snapshotDetail.snapshotId }}</span></el-descriptions-item><el-descriptions-item label="asOf">{{ formatDateTime(snapshotDetail.asOf) }}</el-descriptions-item><el-descriptions-item label="行数">{{ snapshotDetail.rowCount }}</el-descriptions-item><el-descriptions-item label="质量 / 状态"><StatusTag :status="snapshotDetail.qualityStatus" /> / <StatusTag :status="snapshotDetail.status" /></el-descriptions-item><el-descriptions-item label="Checksum" :span="2"><span class="entry-id">{{ snapshotDetail.checksum }}</span></el-descriptions-item></el-descriptions>
          <h3>来源引用</h3><pre class="json-panel">{{ json(snapshotDetail.sourceRefsJson) }}</pre>
          <h3>血缘关系</h3><el-table :data="snapshotDetail.lineage" border stripe row-key="lineageId"><el-table-column prop="sourceType" label="来源类型" min-width="160" /><el-table-column prop="sourceId" label="来源 ID" min-width="240" /><el-table-column prop="relation" label="关系" width="130" /><el-table-column prop="jobCode" label="作业" min-width="160" /></el-table>
        </template>
      </DataState>
    </el-drawer>
  </section>
</template>
