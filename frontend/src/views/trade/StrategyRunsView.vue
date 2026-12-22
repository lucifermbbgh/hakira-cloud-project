<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

import { getStrategyRuns } from '@/api/strategy'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'
import { formatPercent } from '@/utils/formatPercent'

const router = useRouter()
const strategy = ref('')
const mode = ref('')
const requestState = useRequest(getStrategyRuns)
const runs = computed(() => requestState.data.value ?? [])
const strategies = ['etf_momentum', 'dual_ma', 'rsi_reversal']
async function load(): Promise<void> { await requestState.execute({ strategy: strategy.value || undefined, mode: mode.value || undefined, limit: 100 }) }
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="策略运行结果" description="比较真实回测与模拟盘运行的收益、回撤、成交和最新信号；列表为最近 N 条，不伪造分页" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent="load">
        <el-form-item label="策略"><el-select v-model="strategy" clearable placeholder="全部策略" style="width: 190px"><el-option v-for="item in strategies" :key="item" :label="item" :value="item" /></el-select></el-form-item>
        <el-form-item label="模式"><el-select v-model="mode" clearable placeholder="全部模式" style="width: 150px"><el-option label="回测" value="BACKTEST" /><el-option label="模拟盘" value="PAPER" /></el-select></el-form-item>
        <el-form-item><el-button type="primary" native-type="submit">查询</el-button></el-form-item>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="requestState.loading.value && !requestState.data.value" :error="requestState.error.value" :empty="!runs.length && !requestState.loading.value && !requestState.error.value" empty-text="暂无策略运行结果" @retry="load">
        <el-table :data="runs" border stripe row-key="runId" @row-click="(row: { runId: string }) => router.push({ name: 'StrategyRunDetail', params: { runId: row.runId } })">
          <el-table-column label="运行 / 策略" min-width="250"><template #default="{ row }"><div class="subject-cell"><strong class="entry-id strategy-run-link">{{ row.runId }}</strong><span>{{ row.strategy }} · {{ row.windowStart }} ~ {{ row.windowEnd }}</span></div></template></el-table-column>
          <el-table-column label="模式" width="110" align="center"><template #default="{ row }"><el-tag :type="row.mode === 'PAPER' ? 'warning' : 'primary'">{{ row.mode }}</el-tag></template></el-table-column>
          <el-table-column label="期末权益" min-width="140" align="right"><template #default="{ row }"><MoneyText :value="row.finalEquity" /></template></el-table-column>
          <el-table-column label="总收益" width="110" align="right"><template #default="{ row }"><span :class="row.totalReturn >= 0 ? 'money--positive' : 'money--negative'">{{ formatPercent(row.totalReturn) }}</span></template></el-table-column>
          <el-table-column label="基准收益" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.benchmarkReturn) }}</template></el-table-column>
          <el-table-column label="最大回撤" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.maxDrawdown) }}</template></el-table-column>
          <el-table-column prop="sharpe" label="Sharpe" width="100" align="right"><template #default="{ row }">{{ row.sharpe.toFixed(2) }}</template></el-table-column>
          <el-table-column prop="fills" label="成交" width="80" align="right" />
          <el-table-column label="最新信号" min-width="170"><template #default="{ row }">{{ row.latestSignal?.event || '--' }}<div class="text-muted">{{ row.latestSignal?.date || '' }}</div></template></el-table-column>
        </el-table>
      </DataState>
    </el-card>
  </section>
</template>
