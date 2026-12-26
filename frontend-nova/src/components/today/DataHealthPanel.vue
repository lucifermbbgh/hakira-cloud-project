<script setup lang="ts">
import { computed, ref } from 'vue'

import { getLiveStreamJob, isTestEvidence } from '@/api/bigdata'
import type { DataHealthSummary } from '@/api/bigdata'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatDateTime } from '@/utils/format'

const props = defineProps<{ summary: DataHealthSummary }>()
const activeTab = ref('stream')
const failedQuality = computed(() => props.summary.quality.items.filter((item) => ['FAIL', 'FAILED'].includes(item.status)).length)
const liveJob = computed(() => getLiveStreamJob(props.summary))
const streamRows = computed(() => {
  const liveRuns = props.summary.runs.items.filter((item) => item.runMode === 'LIVE')
  return [...liveRuns, ...props.summary.jobs.filter((job) => !liveRuns.some((run) => run.runId === job.runId))]
})
const latestSnapshot = computed(() => props.summary.snapshots.items[0])
const latestPipeline = computed(() => props.summary.pipelines.items[0])
</script>

<template>
  <div class="health-summary" data-testid="data-health">
    <div class="health-strip">
      <div><span>STREAM JOBS</span><strong>{{ summary.jobs.length }}</strong><small>{{ liveJob ? `${liveJob.status} / LIVE` : 'NO LIVE / 查看账本' }}</small></div>
      <div><span>OPEN DLQ</span><strong :class="{ 'text-danger': summary.dlq.total > 0 }">{{ summary.dlq.total }}</strong><small>平台数据事实</small></div>
      <div><span>QUALITY FAIL</span><strong :class="{ 'text-danger': failedQuality > 0 }">{{ failedQuality }}</strong><small>当前查询范围</small></div>
      <div><span>SNAPSHOT</span><StatusTag :status="latestSnapshot?.status || 'EMPTY'" /><small>{{ latestSnapshot?.targetDate || '暂无快照' }}</small></div>
      <div><span>PIPELINE</span><StatusTag :status="latestPipeline?.status || 'EMPTY'" /><small>{{ latestPipeline?.tradeDate || '暂无运行' }}</small></div>
    </div>
    <el-tabs v-model="activeTab" class="health-tabs">
      <el-tab-pane label="流处理 / STREAM" name="stream">
        <el-table :data="streamRows" empty-text="暂无流作业">
          <el-table-column prop="jobCode" label="作业" min-width="210"><template #default="{ row }"><span class="entry-id">{{ row.jobCode }}</span><div class="cell-subtitle">{{ row.runMode }} · {{ row.jobVersion }}</div></template></el-table-column>
          <el-table-column label="状态" width="150"><template #default="{ row }"><StatusTag :status="row.stale ? 'STALE' : row.status" /></template></el-table-column>
          <el-table-column prop="checkpointNo" label="Checkpoint" width="110" align="right" />
          <el-table-column label="输入 / 输出" min-width="140" align="right"><template #default="{ row }"><span class="mono">{{ row.inputCount }} / {{ row.outputCount }}</span></template></el-table-column>
          <el-table-column label="心跳时间" min-width="170"><template #default="{ row }">{{ formatDateTime(row.heartbeatAt) }}</template></el-table-column>
        </el-table>
      </el-tab-pane>
      <el-tab-pane :label="`DLQ / ${summary.dlq.total}`" name="dlq">
        <div class="notice notice--warning health-notice">DLQ 是平台数据健康事实。带有 TEST 标识的证据单独标记，不计为真实业务异常。</div>
        <el-table :data="summary.dlq.items" empty-text="当前没有 OPEN DLQ" max-height="330">
          <el-table-column label="事件 / 来源" min-width="230"><template #default="{ row }"><span class="entry-id">{{ row.eventId || row.dlqId }}</span><div class="cell-subtitle">{{ row.topic }}</div></template></el-table-column>
          <el-table-column prop="reasonCode" label="原因" min-width="170" />
          <el-table-column label="属性" width="100"><template #default="{ row }"><StatusTag :status="isTestEvidence(row) ? 'TEST' : 'OPEN'" /></template></el-table-column>
          <el-table-column label="最近出现" min-width="170"><template #default="{ row }">{{ formatDateTime(row.lastSeenAt) }}</template></el-table-column>
        </el-table>
      </el-tab-pane>
      <el-tab-pane label="质量 / QUALITY" name="quality">
        <el-table :data="summary.quality.items" empty-text="暂无质量结果">
          <el-table-column prop="dataset" label="数据集" min-width="150" />
          <el-table-column prop="ruleCode" label="规则" min-width="180"><template #default="{ row }"><span class="entry-id">{{ row.ruleCode }}</span></template></el-table-column>
          <el-table-column prop="targetDate" label="目标日期" width="110" />
          <el-table-column label="检查 / 失败" width="110" align="right"><template #default="{ row }">{{ row.checkedCount }} / {{ row.failedCount }}</template></el-table-column>
          <el-table-column label="状态" width="110"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
        </el-table>
      </el-tab-pane>
      <el-tab-pane label="快照与账本 / LINEAGE" name="snapshots">
        <div class="ledger-grid">
          <el-table :data="summary.snapshots.items" empty-text="暂无快照">
            <el-table-column prop="snapshotType" label="快照" min-width="150" />
            <el-table-column prop="targetDate" label="日期" width="105" />
            <el-table-column prop="rowCount" label="行数" width="90" align="right" />
            <el-table-column label="状态" width="105"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          </el-table>
          <el-table :data="summary.pipelines.items" empty-text="暂无 pipeline">
            <el-table-column prop="stage" label="阶段" min-width="170" />
            <el-table-column prop="runMode" label="模式" width="90" />
            <el-table-column prop="attempt" label="Attempt" width="80" align="right" />
            <el-table-column label="状态" width="105"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          </el-table>
        </div>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>

<style scoped>
.health-strip { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); border-bottom: 1px solid var(--border-subtle); }
.health-strip > div { display: flex; align-items: flex-start; flex-direction: column; min-height: 100px; padding: 18px 20px; border-right: 1px solid var(--border-subtle); gap: 8px; }
.health-strip > div:last-child { border-right: 0; }
.health-strip span:first-child { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; }
.health-strip strong { font-family: var(--font-mono); font-size: 24px; font-weight: 500; }
.health-strip small { color: var(--text-muted); font-size: 9px; }
.health-tabs { padding: 12px 20px 0; }
.health-notice { margin-bottom: 12px; }
.cell-subtitle { margin-top: 4px; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.ledger-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 18px; }
@media (max-width: 1000px) { .health-strip { grid-template-columns: repeat(3, 1fr); } .ledger-grid { grid-template-columns: 1fr; } }
</style>
