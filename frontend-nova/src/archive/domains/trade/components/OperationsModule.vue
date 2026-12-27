<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getTradeOpsLogs, getTradeOpsOverview } from '@/archive/domains/trade/api'
import { date, dateTime, eventLabel, formatNumber } from '@/archive/domains/trade/format'
import type { TradeOpsLog, TradeOpsOverview } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

defineProps<ArchiveModuleProps>()
const overview = ref<TradeOpsOverview | null>(null)
const logs = ref<TradeOpsLog[]>([])
const action = ref('')
const loading = ref(false)
const error = ref('')
let sequence = 0

const statusEntries = computed(() => Object.entries(overview.value?.ordersByStatus ?? {}))
const logColumns: ArchiveRecordColumn<TradeOpsLog>[] = [
  { key: 'occurredAt', label: '发生时间', value: (row) => dateTime(row.occurredAt), width: '18%' },
  { key: 'action', label: '操作事项', width: '27%' },
  { key: 'operator', label: '操作人', value: (row) => row.operator || '系统任务' },
  { key: 'entityType', label: '业务对象', value: (row) => row.entityType || '--' },
  { key: 'detail', label: '操作说明', value: (row) => row.detail || '无补充说明', width: '32%' },
]

async function load(): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    const [summary, items] = await Promise.all([
      getTradeOpsOverview(), getTradeOpsLogs({ action: action.value.trim() || undefined, limit: 100 }),
    ])
    if (requestId !== sequence) return
    overview.value = summary
    logs.value = items
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

onMounted(() => { void load() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" title="交易运营档案" :kicker="`${entry.english} / READ-ONLY OPERATIONS`" description="汇总真实委托、成交、账户、策略与风险告警数量，并以操作事项和业务对象阅读最近交易日志。">
    <ArchiveDataState :loading="loading" :error="error" :empty="!overview" empty-text="暂无交易运营概览" @retry="load">
      <template v-if="overview">
        <ArchiveMetricGrid>
          <ArchiveMetric label="委托 / 成交" :value="`${formatNumber(overview.orderTotal, 0)} / ${formatNumber(overview.fills, 0)}`" :hint="`最近成交日 ${date(overview.lastFillDate)}`" code="EXECUTION" />
          <ArchiveMetric label="交易账户" :value="formatNumber(overview.accounts, 0)" hint="真实分账账户数量" code="ACCOUNTS" />
          <ArchiveMetric label="策略运行" :value="formatNumber(overview.strategyRuns, 0)" hint="历史回测与模拟盘合计" code="STRATEGIES" />
          <ArchiveMetric label="待处理风险告警" :value="formatNumber(overview.openRiskAlerts, 0)" :tone="overview.openRiskAlerts ? 'danger' : 'success'" :hint="`生成于 ${dateTime(overview.generatedAt)}`" code="RISK" />
        </ArchiveMetricGrid>

        <TradeSection title="委托状态分布" eyebrow="ORDER STATUS REGISTER" :meta="`${statusEntries.length} 种状态 · 总数 ${overview.orderTotal}`">
          <ArchiveDataState :empty="!statusEntries.length" empty-text="当前没有委托状态统计">
            <div class="ops-status-grid"><div v-for="([status, count]) in statusEntries" :key="status"><ArchiveStatus :status="status" /><strong>{{ count }}</strong><span>笔委托</span></div></div>
          </ArchiveDataState>
        </TradeSection>

        <TradeSection title="交易操作流水" eyebrow="OPERATION JOURNAL · LIMIT 100" :meta="`本次返回 ${logs.length} 条 · 限量查询不分页`">
          <form class="ops-filter" @submit.prevent="load"><label>操作类型<input v-model="action" placeholder="例如 ORDER_CREATED"></label><button type="submit" :disabled="loading">筛选日志</button><span>操作名称、时间和说明为主；实体 ID 收在技术详情。</span></form>
          <ArchiveDataState :empty="!logs.length" empty-text="当前条件下没有交易操作日志">
            <ArchiveRecordTable :rows="logs" :columns="logColumns" row-key="id" expandable>
              <template #cell-action="{ row }"><div class="ops-action"><strong>{{ eventLabel(row.action) }}</strong><span>{{ row.action }}</span><ArchiveTechnicalId label="日志技术标识" :value="row.id" /></div></template>
              <template #detail="{ row }"><ArchiveDetailGrid :columns="3" :items="[
                { label: '操作事项', value: eventLabel(row.action) }, { label: '原始动作代码', value: row.action },
                { label: '操作人', value: row.operator || '系统任务' }, { label: '发生时间', value: dateTime(row.occurredAt) },
                { label: '业务对象类型', value: row.entityType || '--' }, { label: '操作说明', value: row.detail || '无补充说明' },
                { label: '业务对象技术标识', value: row.entityId, copy: true }, { label: '日志技术标识', value: row.id, copy: true },
              ]" /></template>
            </ArchiveRecordTable>
          </ArchiveDataState>
        </TradeSection>
      </template>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.ops-status-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.ops-status-grid > div { display: flex; align-items: flex-start; min-height: 100px; flex-direction: column; padding: 16px; border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); gap: 9px; }
.ops-status-grid strong { margin-top: auto; font-family: var(--archive-mono); font-size: 24px; font-weight: 400; }
.ops-status-grid > div > span { color: var(--archive-muted); font-size: 8px; }
.ops-filter { display: grid; grid-template-columns: minmax(230px, 360px) auto minmax(200px, 1fr); align-items: end; margin-bottom: 18px; gap: 12px; }
.ops-filter label { display: flex; flex-direction: column; color: var(--archive-muted); font-size: 9px; gap: 7px; }
.ops-filter input { height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); font-size: 11px; }
.ops-filter button { height: 38px; padding: 0 18px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; }
.ops-filter > span { align-self: center; color: var(--archive-muted); font-size: 9px; line-height: 1.6; }
.ops-action { display: flex; align-items: flex-start; flex-direction: column; gap: 6px; }
.ops-action strong { font-size: 12px; font-weight: 500; }
.ops-action > span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
@media (max-width: 1100px) { .ops-status-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); } }
@media (max-width: 720px) { .ops-filter { grid-template-columns: 1fr; } }
@media (max-width: 520px) { .ops-status-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
