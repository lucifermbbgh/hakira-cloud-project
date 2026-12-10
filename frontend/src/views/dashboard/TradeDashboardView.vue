<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted } from 'vue'
import type { EChartsOption } from 'echarts'

import { getTradeAccounts, getTradePositions, getTradeReconcile } from '@/api/trade'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import AccountSummaryCards from '@/components/trade/AccountSummaryCards.vue'
import PositionDistributionChartNote from '@/components/trade/PositionDistributionChartNote.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import ReconcileSummary from '@/components/trade/ReconcileSummary.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'

const { data, loading, error, execute } = useRequest(async () => {
  const accounts = await getTradeAccounts()
  const [positions, reconcile] = await Promise.all([
    getTradePositions(),
    getTradeReconcile(accounts[0]?.accountId || undefined),
  ])
  return { accounts, positions, reconcile }
})

const positions = computed(() => data.value?.positions ?? [])
const chartOption = computed<EChartsOption>(() => ({
  tooltip: { trigger: 'item', formatter: '{b}<br/>成本：{c}（{d}%）' },
  legend: { bottom: 0, left: 'center' },
  color: ['#315efb', '#35b687', '#f1a644', '#8d6ee8', '#51b7d9'],
  series: [{
    name: '持仓成本',
    type: 'pie',
    radius: ['45%', '70%'],
    center: ['50%', '43%'],
    label: { show: false },
    data: positions.value.map((item) => ({ name: item.name || item.code, value: Number(item.costAmount || 0) })),
  }],
}))

async function load(): Promise<void> {
  await execute()
}

onMounted(load)
usePolling(load).start()
</script>

<template>
  <section>
    <PageHeader title="交易驾驶舱" description="汇总模拟账户、持仓成本及交易账簿对账状态">
      <template #extra>
        <el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </template>
    </PageHeader>
    <DataState :loading="loading && !data" :error="error" :empty="false" @retry="load">
      <template v-if="data">
        <AccountSummaryCards :account="data.accounts[0]" :positions="data.positions" />
        <el-alert
          title="当前接口未提供市值、浮动盈亏、每日盈亏及账户总权益，相关指标不做模拟计算。"
          type="info"
          :closable="false"
          show-icon
          class="dashboard-notice"
        />
        <div class="dashboard-grid">
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">当前持仓 <small>{{ data.positions.length }} 个标的</small></div></template>
            <PositionTable :positions="data.positions" />
          </el-card>
          <el-card class="panel-card" shadow="never">
            <template #header><div class="panel-title">持仓成本分布 <small>非市值分布</small></div></template>
            <BaseChart v-if="positions.length" :option="chartOption" />
            <el-empty v-else description="暂无持仓成本数据" />
            <PositionDistributionChartNote />
          </el-card>
        </div>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header>
            <div class="panel-title">
              <span>每日对账 <small>账户 {{ data.reconcile.accountId || data.accounts[0]?.accountId }}</small></span>
              <router-link to="/trade/reconcile" class="panel-link">查看对账详情 →</router-link>
            </div>
          </template>
          <ReconcileSummary :reconcile="data.reconcile" />
        </el-card>
      </template>
    </DataState>
  </section>
</template>
