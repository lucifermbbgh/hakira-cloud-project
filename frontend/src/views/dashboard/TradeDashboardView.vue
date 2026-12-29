<script setup lang="ts">
import Decimal from 'decimal.js'
import dayjs from 'dayjs'
import { ElMessage } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import type { EChartsOption } from 'echarts'

import { createTradeAccount, getDailyPnl, getTradeAccount, getTradePositions, getTradeReconcile } from '@/api/trade'
import type { TradePosition } from '@/api/trade'
import { getMarketDatasets } from '@/api/market'
import { getCurrentIdentity } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import AccountSummaryCards from '@/components/trade/AccountSummaryCards.vue'
import AccountRealizedPnlCard from '@/components/trade/AccountRealizedPnlCard.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import ReconcileSummary from '@/components/trade/ReconcileSummary.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'
import { formatAmount, sumAmounts } from '@/utils/formatAmount'

const accountStore = useTradeAccountStore()
const accountId = computed({ get: () => accountStore.selectedAccountId, set: (value: string) => accountStore.select(value) })
const pnlRange = ref<[string, string] | null>(null)
const today = dayjs().format('YYYY-MM-DD')
const { data, loading, error, execute } = useRequest(async (id: string) => {
  const [positions, reconcile, overview, dailyPnl, datasets] = await Promise.all([
    getTradePositions(id), getTradeReconcile(id), getTradeAccount(id), getDailyPnl(pnlRange.value?.[0], pnlRange.value?.[1] ?? today, id), getMarketDatasets('DAILY'),
  ])
  const marketDate = datasets.reduce((latest, dataset) => dataset.dateTo && dataset.dateTo > latest ? dataset.dateTo : latest, '')
  return { positions, reconcile, overview, dailyPnl, marketDate }
})
const positions = computed(() => data.value?.positions ?? [])
const positionValue = (item: TradePosition): string | number => item.marketValue ?? item.costAmount ?? 0
const chartPositions = computed(() => positions.value.filter((item) => new Decimal(positionValue(item)).gt(0)))
const chartTotal = computed(() => sumAmounts(chartPositions.value.map(positionValue)))
const chartColors = ['#5470c6', '#91cc75', '#fac858', '#ee6666', '#73c0de', '#3ba272', '#fc8452', '#9a60b4']
const chartLegend = computed(() => {
  const total = new Decimal(chartTotal.value)
  return chartPositions.value.map((item, index) => {
    const value = positionValue(item)
    return {
      code: item.code,
      name: item.name || item.code,
      value,
      percent: new Decimal(value).div(total).mul(100).toFixed(2),
      color: chartColors[index % chartColors.length],
    }
  })
})
const chartOption = computed<EChartsOption>(() => ({
  color: chartColors,
  tooltip: { trigger: 'item', formatter: '{b}<br/>市值：{c}（{d}%）' },
  series: [{
    name: '持仓市值',
    type: 'pie',
    radius: ['38%', '58%'],
    center: ['50%', '50%'],
    minShowLabelAngle: 8,
    label: { show: true, fontSize: 10, color: '#52617d' },
    labelLine: { show: true, length: 8, length2: 6 },
    labelLayout: { hideOverlap: true },
    data: chartLegend.value.map((item) => ({ name: item.name, value: Number(item.value), label: { formatter: `${item.percent}%` } })),
  }],
}))
const pnlOption = computed<EChartsOption>(() => ({ color: ['#315efb'], tooltip: { trigger: 'axis' }, grid: { left: 64, right: 24, top: 28, bottom: 60 }, xAxis: { type: 'category', data: data.value?.dailyPnl.map((item) => item.tradeDate) ?? [], axisLabel: { rotate: 28 } }, yAxis: { type: 'value' }, series: [{ name: '每日净盈亏', type: 'line', smooth: true, data: data.value?.dailyPnl.map((item) => Number(item.netPnl ?? 0)) ?? [] }] }))
const permissions = ref<string[]>([])
const accountDialog = ref(false)
const saving = ref(false)
const accountForm = reactive({ accountId: '', name: '', initialCash: '200000.00' })
async function loadData(): Promise<void> { if (accountId.value) await execute(accountId.value) }
async function load(): Promise<void> { await accountStore.load(); await loadData() }
async function openAccount(): Promise<void> {
  saving.value = true
  try { await createTradeAccount({ ...accountForm }); ElMessage.success('开户成功'); accountDialog.value = false; await accountStore.load(true); accountStore.select(accountForm.accountId) } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
watch(accountId, () => { void loadData() })
onMounted(async () => { await load(); try { permissions.value = (await getCurrentIdentity()).permissions } catch { permissions.value = [] } })
usePolling(loadData).start()
</script>

<template>
  <section>
    <PageHeader title="交易驾驶舱" description="按账户汇总权益、每日盈亏、持仓估值及交易账簿对账状态">
      <template #extra><el-button :disabled="!permissions.includes('TRADE_ACCOUNT')" @click="accountDialog = true">开设账户</el-button><el-button :loading="loading" @click="loadData">刷新</el-button></template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never"><el-form inline><el-form-item label="交易账户"><el-select v-model="accountId" :loading="accountStore.loading" style="width: 280px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="`${account.name}（${account.accountId}）`" :value="account.accountId" /></el-select></el-form-item><el-form-item label="盈亏区间"><el-date-picker v-model="pnlRange" type="daterange" value-format="YYYY-MM-DD" start-placeholder="最早记录" end-placeholder="截至今日" style="width: 260px" @change="loadData" /></el-form-item><el-form-item><el-button :disabled="!pnlRange" @click="pnlRange = null; loadData()">截至今日</el-button></el-form-item></el-form></el-card>
    <DataState :loading="loading && !data" :error="error" :empty="false" @retry="loadData"><template v-if="data">
      <AccountSummaryCards :account="accountStore.selectedAccount" :overview="data.overview" :positions="data.positions" />
      <AccountRealizedPnlCard :account-id="accountId" :rows="data.dailyPnl" :from-date="pnlRange?.[0]" :to-date="pnlRange?.[1] ?? today" :loading="loading" :error="error" @retry="loadData" />
      <el-alert :title="`持仓估值口径：最新可用日线收盘；DAILY 数据集 asOf ${data.marketDate || '未提供'}。仅展示正持仓，市值与浮动盈亏随最新日线更新。`" type="info" :closable="false" class="page-notice" data-testid="dashboard-valuation-asof" />
      <div class="dashboard-grid"><el-card class="panel-card" shadow="never"><template #header><div class="panel-title">当前持仓 <small>{{ data.positions.length }} 个标的</small></div></template><PositionTable :positions="data.positions" /></el-card><el-card class="panel-card position-distribution-card" shadow="never">
          <template #header><div class="panel-title">持仓市值分布 <small>{{ accountId }}<span v-if="data.marketDate"> · 数据截至 {{ data.marketDate }}</span></small></div></template>
          <template v-if="chartPositions.length">
            <div class="position-chart-wrap">
              <BaseChart class="position-distribution-chart" :option="chartOption" aria-label="正市值持仓分布饼图，金额和占比见下方图例" />
              <div class="position-chart-total"><span>持仓总市值</span><strong>¥{{ formatAmount(chartTotal) }}</strong></div>
            </div>
            <div class="position-legend" aria-label="持仓市值图例">
              <div v-for="item in chartLegend" :key="item.code" class="position-legend__item"><i :style="{ backgroundColor: item.color }" /><span>{{ item.name }} {{ item.percent }}% · ¥{{ formatAmount(item.value) }}</span></div>
            </div>
          </template>
          <el-empty v-else description="暂无持仓市值数据" />
        </el-card></div>
      <el-card class="panel-card reconcile-panel" shadow="never"><template #header><div class="panel-title">每日已实现净盈亏 <small>{{ data.dailyPnl.length }} 个交易日</small></div></template><BaseChart v-if="data.dailyPnl.length" :option="pnlOption" /><el-empty v-else description="该账户暂无每日盈亏" /></el-card>
      <el-card class="panel-card reconcile-panel" shadow="never"><template #header><div class="panel-title"><span>每日对账 <small>账户 {{ data.reconcile.accountId || accountId }}</small></span><router-link to="/trade/reconcile" class="panel-link">查看对账详情 →</router-link></div></template><ReconcileSummary :reconcile="data.reconcile" /></el-card>
    </template></DataState>
    <el-dialog v-model="accountDialog" title="开设交易账户" width="460px"><el-alert title="开户会写入 TRADE_ACCOUNT 辅助维度并生成真实开户凭证。" type="warning" :closable="false" class="page-notice" /><el-form label-position="top"><el-form-item label="账户 ID" required><el-input v-model="accountForm.accountId" placeholder="例如 SIM-ACCT-03" /></el-form-item><el-form-item label="账户名称" required><el-input v-model="accountForm.name" /></el-form-item><el-form-item label="初始资金" required><el-input v-model="accountForm.initialCash" /></el-form-item></el-form><template #footer><el-button @click="accountDialog = false">取消</el-button><el-button type="primary" :loading="saving" @click="openAccount">确认开户</el-button></template></el-dialog>
  </section>
</template>
