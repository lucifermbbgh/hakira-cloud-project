<script setup lang="ts">
import { ArrowLeft } from '@element-plus/icons-vue'
import { computed, watch } from 'vue'
import type { EChartsOption } from 'echarts'
import { useRoute, useRouter } from 'vue-router'

import { getStrategyDecisions, getStrategyEquity, getStrategyFills, getStrategyRun } from '@/api/strategy'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatPercent } from '@/utils/formatPercent'

const route = useRoute()
const router = useRouter()
const runId = computed(() => String(route.params.runId || ''))
const requestState = useRequest(async (id: string) => {
  const [run, equity, fills, decisions] = await Promise.all([getStrategyRun(id), getStrategyEquity(id), getStrategyFills(id), getStrategyDecisions(id)])
  return { run, equity, fills, decisions }
})
const data = computed(() => requestState.data.value)
const chartOption = computed<EChartsOption>(() => ({
  color: ['#315efb', '#f1a644'], tooltip: { trigger: 'axis' }, legend: { top: 0 },
  grid: { left: 58, right: 24, top: 46, bottom: 64 },
  xAxis: { type: 'category', data: data.value?.equity.map((item) => item.date) ?? [], axisLabel: { rotate: 25 } },
  yAxis: { type: 'value', name: '净值（起点=100）' },
  series: [
    { name: '策略', type: 'line', showSymbol: false, data: data.value?.equity.map((item) => item.strategyNav) ?? [] },
    { name: '基准', type: 'line', showSymbol: false, data: data.value?.equity.map((item) => item.benchmarkNav) ?? [] },
  ],
}))
function json(value: unknown): string { return JSON.stringify(value ?? {}, null, 2) }
watch(runId, (id) => { if (id) void requestState.execute(id) }, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="策略运行详情" :description="data?.run.label || runId">
      <template #extra><el-button :icon="ArrowLeft" @click="router.push({ name: 'StrategyRuns' })">返回策略列表</el-button></template>
    </PageHeader>
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value && !requestState.error.value" @retry="requestState.execute(runId)">
      <template v-if="data">
        <div class="metric-grid">
          <div class="metric-card"><div class="metric-card__label">期末权益</div><div class="metric-card__value"><MoneyText :value="data.run.finalEquity" /></div><div class="metric-card__hint">初始 {{ data.run.initialCash }}</div></div>
          <div class="metric-card"><div class="metric-card__label">总收益 / 超额</div><div class="metric-card__value">{{ formatPercent(data.run.totalReturn) }}</div><div class="metric-card__hint">超额 {{ formatPercent(data.run.excessReturn) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">最大回撤</div><div class="metric-card__value">{{ formatPercent(data.run.maxDrawdown) }}</div><div class="metric-card__hint">年化 {{ formatPercent(data.run.annualizedReturn) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">Sharpe / Calmar</div><div class="metric-card__value">{{ data.run.sharpe.toFixed(2) }}</div><div class="metric-card__hint">Calmar {{ data.run.calmar.toFixed(2) }}</div></div>
        </div>
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">策略与基准净值 <small>{{ data.equity.length }} 个交易日 · {{ data.run.mode }}</small></div></template>
          <BaseChart v-if="data.equity.length" :option="chartOption" /><el-empty v-else description="暂无净值序列" />
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <el-tabs>
            <el-tab-pane :label="`成交明细（${data.fills.length}）`">
              <el-table :data="data.fills" border stripe max-height="520" row-key="fillId">
                <el-table-column prop="tradeDate" label="日期" width="115" /><el-table-column prop="code" label="标的" width="100" />
                <el-table-column label="方向" width="85" align="center"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
                <el-table-column prop="qty" label="数量" width="110" align="right" /><el-table-column label="价格" width="100" align="right"><template #default="{ row }">{{ row.price }}</template></el-table-column>
                <el-table-column label="金额" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column>
                <el-table-column label="费用" min-width="110" align="right"><template #default="{ row }"><MoneyText :value="row.totalFee" /></template></el-table-column>
                <el-table-column prop="fillId" label="成交号" min-width="200" />
              </el-table>
            </el-tab-pane>
            <el-tab-pane :label="`决策明细（${data.decisions.length}）`">
              <el-table :data="data.decisions" border stripe max-height="520">
                <el-table-column prop="date" label="日期" width="120" /><el-table-column prop="event" label="事件" min-width="180" />
                <el-table-column label="决策内容" min-width="520"><template #default="{ row }"><pre class="json-cell">{{ json(row.detail) }}</pre></template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane label="参数与最新信号">
              <el-descriptions :column="2" border><el-descriptions-item label="策略">{{ data.run.strategy }}</el-descriptions-item><el-descriptions-item label="基准">{{ data.run.benchmarkCode }}</el-descriptions-item><el-descriptions-item label="窗口">{{ data.run.windowStart }} ~ {{ data.run.windowEnd }}</el-descriptions-item><el-descriptions-item label="交易日">{{ data.run.tradingDays }}</el-descriptions-item></el-descriptions>
              <div class="strategy-json-grid"><div><h3>策略参数</h3><pre class="json-panel">{{ json(data.run.params) }}</pre></div><div><h3>最新信号</h3><pre class="json-panel">{{ json(data.run.latestSignal) }}</pre></div></div>
            </el-tab-pane>
          </el-tabs>
        </el-card>
      </template>
    </DataState>
  </section>
</template>
