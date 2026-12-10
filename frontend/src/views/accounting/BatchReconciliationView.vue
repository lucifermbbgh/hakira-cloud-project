<script setup lang="ts">
import { Refresh, VideoPlay } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import { getReconciliationResults, getReconciliationRuns, runReconciliation } from '@/api/task'
import ReconciliationResultTable from '@/components/accounting/ReconciliationResultTable.vue'
import ReconciliationRunTable from '@/components/accounting/ReconciliationRunTable.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'
import type { ReconciliationRun } from '@/types/task'

const runsRequest = useRequest(getReconciliationRuns)
const resultsRequest = useRequest(getReconciliationResults)
const runs = computed(() => runsRequest.data.value ?? [])
const results = computed(() => resultsRequest.data.value ?? [])
const selectedRunId = ref('')
const running = ref(false)

async function load(): Promise<void> {
  const data = await runsRequest.execute()
  if (data?.length && !data.some((run) => run.runId === selectedRunId.value)) {
    selectedRunId.value = data[0]?.runId ?? ''
  }
  await resultsRequest.execute(selectedRunId.value || undefined)
}

function selectRun(run: ReconciliationRun): void {
  selectedRunId.value = run.runId
  void resultsRequest.execute(run.runId)
}

async function handleRun(): Promise<void> {
  try {
    await ElMessageBox.confirm('将执行 4 条对账规则并记录运行结果，不修改会计凭证。是否继续？', '执行批处理对账', {
      type: 'warning',
      confirmButtonText: '执行对账',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  running.value = true
  try {
    const result = await runReconciliation()
    selectedRunId.value = result.runId
    ElMessage.success(`对账完成：${result.ruleCount} 条规则，${result.hitCount} 条命中`)
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    running.value = false
  }
}

onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="批处理对账" description="执行凭证、成交和持仓一致性规则，并查看每次运行结果">
      <template #extra>
        <el-button :icon="Refresh" :loading="runsRequest.loading.value || resultsRequest.loading.value" @click="load">刷新</el-button>
        <el-button type="primary" :icon="VideoPlay" :loading="running" @click="handleRun">执行对账</el-button>
      </template>
    </PageHeader>
    <el-card class="panel-card" shadow="never">
      <template #header><div class="panel-title">运行历史 <small>{{ runs.length }} 次</small></div></template>
      <DataState :loading="runsRequest.loading.value && !runsRequest.data.value" :error="runsRequest.error.value" :empty="!runs.length && !runsRequest.loading.value && !runsRequest.error.value" empty-text="暂无对账运行记录" @retry="load">
        <ReconciliationRunTable :runs="runs" :selected-run-id="selectedRunId" @select="selectRun" />
      </DataState>
    </el-card>
    <el-card class="panel-card reconciliation-results" shadow="never">
      <template #header><div class="panel-title">规则结果 <small>{{ selectedRunId || '最近一次' }}</small></div></template>
      <DataState :loading="resultsRequest.loading.value && !resultsRequest.data.value" :error="resultsRequest.error.value" :empty="!results.length && !resultsRequest.loading.value && !resultsRequest.error.value" empty-text="本次运行没有规则结果" @retry="load">
        <ReconciliationResultTable :results="results" />
      </DataState>
    </el-card>
  </section>
</template>
