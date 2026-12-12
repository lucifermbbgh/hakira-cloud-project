<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted } from 'vue'
import type { EChartsOption } from 'echarts'

import { getDailyPnl, getTradeAccount, getTradeAccounts, getTradePositions, getTradeReconcile } from '@/api/trade'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import AccountSummaryCards from '@/components/trade/AccountSummaryCards.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import ReconcileSummary from '@/components/trade/ReconcileSummary.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'

const { data, loading, error, execute } = useRequest(async () => {
  const accounts = await getTradeAccounts()
  const accountId = accounts[0]?.accountId || undefined
  const [positions, reconcile, overview, dailyPnl] = await Promise.all([
    getTradePositions(), getTradeReconcile(accountId), getTradeAccount(accountId), getDailyPnl(),
  ])
  return { accounts, positions, reconcile, overview, dailyPnl }
})

const positions = computed(() => data.value?.positions ?? [])
const chartOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'item', formatter: '{b}<br/>市值：{c}（{d}%）' },
  legend: { bottom: 0, left: 'center' },
  color: ['#315efb', '#35b687', '#f1a644', '#8d6ee8', '#51b7d9'],
  series: [{
    name: '持仓市值', type: 'pie', radius: ['45%', '70%'], center: ['50%', '43%'], label: { show: false },
    data: positions.value.map((item) => ({ name: item.name || item.code, value: Number(item.marketValue ?? item.costAmount ?? 0) })),
  }],
}))
const pnlOption = computed<EChartsOption>(() => ({
  color: ['#315efb'],
  tooltip: { trigger: 'axis' },
  grid: { left: 64, right: 24, top: 28, bottom: 60 },
  xAxis: { type: 'category', data: data.value?.dailyPnl.map((item) => item.tradeDate) ?? [], axisLabel: { rotate: 28 } },
  yAxis: { type: 'value' },
  series: [{ name: '每日净盈亏', type: 'line', smooth: true, data: data.value?.dailyPnl.map((item) => Number(item.netPnl ?? 0)) ?? [] }],
}))

async function load(): Promise<void> { await execute() }
onMounted(load)
usePolling(load).start()
</script>

<template>
  <section>
    <PageHeader title="交易驾驶舱" description="汇总账户权益、每日盈亏、持仓估值及交易账簿对账状态">
      <template #extra><el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button></template>
    </PageHeader>
    <DataState :loading="loading && !data" :error="error" :empty="false" @retry="load">
      <template v-if="data">
        <AccountSummaryCards :account="data.accounts[0]" :overview="data.overview" :positions="data.positions" />
        <div class="dashboard-grid">
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">当前持仓 <small>{{ data.positions.length }} 个标的</small></div></template>
            <PositionTable :positions="data.positions" />
          </el-card>
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">持仓市值分布 <small>来自真实账户估值</small></div></template>
            <BaseChart v-if="positions.length" :option="chartOption" />
            <el-empty v-else description="暂无持仓市值数据" />
          </el-card>
        </div>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header><div class="panel-title">每日已实现净盈亏 <small>{{ data.dailyPnl.length }} 个交易日</small></div></template>
          <BaseChart v-if="data.dailyPnl.length" :option="pnlOption" />
          <el-empty v-else description="暂无每日盈亏数据" />
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header>
            <div class="panel-title"><span>每日对账 <small>账户 {{ data.reconcile.accountId || data.overview.accountId }}</small></span><router-link to="/trade/reconcile" class="panel-link">查看对账详情 →</router-link></div>
          </template>
          <ReconcileSummary :reconcile="data.reconcile" />
        </el-card>
      </template>
    </DataState>
  </section>
</template>
