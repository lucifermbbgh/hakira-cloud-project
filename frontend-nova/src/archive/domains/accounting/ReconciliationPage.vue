<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'

import { getReconciliationResults, getReconciliationRuns } from './api'
import type { ReconciliationResult, ReconciliationRun } from './api'
import AccountingModule from './components/AccountingModule.vue'
import { errorMessage, formatDateTime, reconciliationStatusLabel } from './format'

defineProps<ArchiveModuleProps>()

const runs = ref<ReconciliationRun[]>([])
const results = ref<ReconciliationResult[]>([])
const selectedRunId = ref('')
const runsLoading = ref(false)
const resultsLoading = ref(false)
const runsInitialized = ref(false)
const resultsInitialized = ref(false)
const runsError = ref('')
const resultsError = ref('')
let resultsRequestId = 0

const selectedRun = computed(() => runs.value.find((run) => run.runId === selectedRunId.value))
const detailItems = computed(() => [
  { label: '开始时间', value: formatDateTime(selectedRun.value?.startTime) },
  { label: '结束时间', value: formatDateTime(selectedRun.value?.endTime) },
  { label: '运行状态', value: reconciliationStatusLabel(selectedRun.value?.status ?? '') },
  { label: '运行 ID（技术索引）', value: selectedRun.value?.runId, copy: true, mono: true },
])
const columns: ArchiveRecordColumn<ReconciliationResult>[] = [
  { key: 'rule', label: '对账规则', width: '30%' }, { key: 'status', label: '规则状态', align: 'center' },
  { key: 'hitCount', label: '命中条数', align: 'right' }, { key: 'detail', label: '核对说明', width: '35%' },
  { key: 'createdAt', label: '结果时间' },
]

async function loadResults(runId: string): Promise<void> {
  const requestId = ++resultsRequestId
  resultsLoading.value = true
  resultsError.value = ''
  try {
    const data = await getReconciliationResults(runId || undefined)
    if (requestId !== resultsRequestId || selectedRunId.value !== runId) return
    results.value = data
  } catch (reason) {
    if (requestId !== resultsRequestId || selectedRunId.value !== runId) return
    results.value = []
    resultsError.value = errorMessage(reason)
  } finally {
    if (requestId === resultsRequestId && selectedRunId.value === runId) {
      resultsLoading.value = false
      resultsInitialized.value = true
    }
  }
}

async function selectRun(run: ReconciliationRun): Promise<void> {
  selectedRunId.value = run.runId
  await loadResults(run.runId)
}

async function load(): Promise<void> {
  resultsRequestId += 1
  resultsLoading.value = false
  runsLoading.value = true
  runsError.value = ''
  try {
    runs.value = await getReconciliationRuns()
    const selected = runs.value.find((run) => run.runId === selectedRunId.value) ?? runs.value[0]
    selectedRunId.value = selected?.runId ?? ''
    results.value = []
    resultsInitialized.value = false
    if (selected) await loadResults(selected.runId)
  } catch (reason) {
    runs.value = []
    results.value = []
    runsError.value = errorMessage(reason)
  } finally {
    runsLoading.value = false
    runsInitialized.value = true
  }
}

onMounted(load)
</script>

<template>
  <AccountingModule module-id="accounting-reconciliation" title="批处理对账档案" kicker="ACCOUNTING / RECONCILIATION" description="按运行时间回溯对账批次，以规则中文名、核对状态和命中结果阅读真实差异。">
    <template #actions><button class="archive-button" type="button" :disabled="runsLoading || resultsLoading" @click="load">刷新档案 ↻</button></template>
    <ArchiveDataState :loading="runsLoading" :error="runsError" :empty="runsInitialized && runs.length === 0" empty-text="暂无真实对账运行记录" @retry="load">
      <ArchiveMetricGrid :columns="3">
        <ArchiveMetric label="对账运行" :value="runs.length" hint="已归档运行批次" code="RUNS" />
        <ArchiveMetric label="本次规则" :value="selectedRun?.ruleCount ?? 0" :hint="selectedRun ? formatDateTime(selectedRun.startTime) : '未选择运行'" code="RULES" />
        <ArchiveMetric label="本次命中" :value="selectedRun?.hitCount ?? 0" :hint="reconciliationStatusLabel(selectedRun?.status ?? '')" code="HITS" :tone="selectedRun?.hitCount ? 'warning' : 'success'" />
      </ArchiveMetricGrid>
      <div class="accounting-two-column">
        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">RUN HISTORY</span><h2>运行历史</h2><p>以开始时间与规则规模定位批次。</p></div></header>
          <div class="accounting-selector">
            <button v-for="(run, index) in runs" :key="run.runId" type="button" :class="{ 'is-active': run.runId === selectedRunId }" @click="selectRun(run)">
              <strong>{{ formatDateTime(run.startTime) }}</strong><span>第 {{ runs.length - index }} 批 · {{ run.ruleCount }} 条规则 · {{ run.hitCount }} 条命中</span><small>{{ run.runId }}</small>
            </button>
          </div>
        </section>
        <div class="accounting-panel-stack">
          <section v-if="selectedRun" class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">RUN SUMMARY</span><h2>{{ formatDateTime(selectedRun.startTime) }} 对账批次</h2></div><ArchiveStatus :status="selectedRun.status" :label="reconciliationStatusLabel(selectedRun.status)" /></header>
            <div class="archive-panel__body"><ArchiveDetailGrid :items="detailItems" /></div>
          </section>
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">RULE RESULTS</span><h2>中文规则结果</h2><p>命中数与说明保持接口原意。</p></div></header>
            <div class="archive-panel__body">
              <ArchiveDataState :loading="resultsLoading" :error="resultsError" :empty="resultsInitialized && results.length === 0" empty-text="本次运行没有规则结果" @retry="loadResults(selectedRunId)">
                <ArchiveRecordTable :rows="results" :columns="columns" row-key="ruleCode">
                  <template #cell-rule="{ row }"><div class="accounting-record-primary"><strong>{{ row.ruleName || '规则名称未返回' }}</strong><span>{{ row.ruleCode }}</span></div></template>
                  <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="reconciliationStatusLabel(row.status)" /></template>
                  <template #cell-createdAt="{ row }">{{ formatDateTime(row.createdAt) }}</template>
                </ArchiveRecordTable>
              </ArchiveDataState>
            </div>
          </section>
        </div>
      </div>
    </ArchiveDataState>
  </AccountingModule>
</template>
