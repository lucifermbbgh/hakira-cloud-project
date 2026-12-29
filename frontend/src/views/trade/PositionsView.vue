<script setup lang="ts">
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref, watch } from 'vue'

import { getTradeAccount, getTradePositions, unlockTradePositions } from '@/api/trade'
import { getMarketDatasets } from '@/api/market'
import { getCurrentIdentity } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import AccountCashOverview from '@/components/trade/AccountCashOverview.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const accountStore = useTradeAccountStore()
const accountId = computed({ get: () => accountStore.selectedAccountId, set: (value: string) => accountStore.select(value) })
const { data, loading, error, execute } = useRequest(getTradePositions)
const { data: accountData, loading: accountLoading, error: accountError, execute: loadAccount, reset: resetAccount } = useRequest(getTradeAccount)
const { data: datasets, error: datasetError, execute: loadDatasets } = useRequest(getMarketDatasets)
const positions = computed(() => data.value ?? [])
const marketAsOf = computed(() => (datasets.value ?? []).reduce((latest, dataset) => dataset.dateTo && dataset.dateTo > latest ? dataset.dateTo : latest, ''))
const canOrder = ref(false)
const unlocking = ref(false)
async function load(): Promise<void> {
  const selectedAccountId = accountId.value
  if (!selectedAccountId) { resetAccount(); return }
  await Promise.all([execute(selectedAccountId), loadAccount(selectedAccountId), loadDatasets('DAILY')])
}
async function unlock(): Promise<void> {
  try { await ElMessageBox.confirm(`将 ${accountId.value} 的可用数量解锁为当前持仓总量？`, 'T+1 日终解锁', { type: 'warning' }) } catch { return }
  unlocking.value = true
  try { await unlockTradePositions({ tradeDate: dayjs().format('YYYY-MM-DD'), accountId: accountId.value }); ElMessage.success('解锁成功'); await load() } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { unlocking.value = false }
}
watch(accountId, () => { resetAccount(); void load() })
onMounted(async () => { await accountStore.load(); await load(); try { canOrder.value = (await getCurrentIdentity()).permissions.includes('TRADE_ORDER') } catch { canOrder.value = false } })
usePolling(load).start()
</script>

<template>
  <section><PageHeader title="持仓与 T+1 可卖数量" description="按账户查看数量、当日可卖数量、成本、市值和浮动盈亏"><template #extra><el-button :disabled="!canOrder" :loading="unlocking" @click="unlock">日终解锁</el-button></template></PageHeader>
    <el-card class="panel-card filter-card" shadow="never"><el-form inline><el-form-item label="交易账户"><el-select v-model="accountId" style="width: 280px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="`${account.name}（${account.accountId}）`" :value="account.accountId" /></el-select></el-form-item></el-form></el-card>
    <AccountCashOverview v-if="accountData" :account="accountData" />
    <DataState v-else :loading="accountLoading" :error="accountError" :empty="false" @retry="load" />
    <el-alert v-if="datasetError" title="行情日期加载失败，估值仍以接口返回的最新日线价格为准；DAILY asOf 暂不可用" type="warning" :closable="false" class="page-notice"><el-button link type="primary" @click="load">重试行情日期</el-button></el-alert>
    <el-alert v-else :title="`估值口径：最新可用日线收盘；DAILY 数据集 asOf ${marketAsOf || '未提供'}。仅展示持仓数量大于 0 的标的，市值与浮动盈亏随最新日线更新。`" type="info" :closable="false" class="page-notice" data-testid="position-valuation-asof" />
    <el-card class="panel-card" shadow="never"><DataState :loading="loading && !data" :error="error" :empty="!loading && positions.length === 0" @retry="load"><PositionTable :positions="positions" :loading="loading" /></DataState></el-card>
  </section>
</template>
