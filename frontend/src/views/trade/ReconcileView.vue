<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'

import { getTradeAccounts, getTradeReconcile, getTradeReconcileDetail } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import ReconcileSummary from '@/components/trade/ReconcileSummary.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'

const accountId = ref('')
const accountsRequest = useRequest(getTradeAccounts)
const reconcileRequest = useRequest(getTradeReconcile)
const detailRequest = useRequest(getTradeReconcileDetail)
const accounts = computed(() => accountsRequest.data.value ?? [])
const reconcile = computed(() => reconcileRequest.data.value)
const detail = computed(() => detailRequest.data.value)

async function loadReconcile(): Promise<void> {
  await Promise.all([
    reconcileRequest.execute(accountId.value || undefined),
    detailRequest.execute(accountId.value || undefined),
  ])
}

async function load(): Promise<void> {
  const accountData = await accountsRequest.execute()
  if (accountData?.length && !accountData.some((item) => item.accountId === accountId.value)) accountId.value = accountData[0]?.accountId ?? ''
  await loadReconcile()
}

onMounted(load)
usePolling(loadReconcile).start()
</script>

<template>
  <section>
    <PageHeader title="每日对账" description="核对交易域与会计账簿的现金、持仓成本、已实现盈亏和标的明细">
      <template #extra><el-button :icon="Refresh" :loading="reconcileRequest.loading.value || detailRequest.loading.value" @click="loadReconcile">重新核对</el-button></template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never">
      <div class="reconcile-toolbar">
        <span>模拟账户</span>
        <el-select v-model="accountId" :loading="accountsRequest.loading.value" placeholder="选择账户" style="width: 260px" @change="loadReconcile">
          <el-option v-for="account in accounts" :key="account.accountId" :label="account.name + '（' + account.accountId + '）'" :value="account.accountId" />
        </el-select>
        <span v-if="accountsRequest.error.value" class="text-danger">{{ accountsRequest.error.value }}</span>
      </div>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="reconcileRequest.loading.value && !reconcile" :error="reconcileRequest.error.value" :empty="false" @retry="loadReconcile">
        <ReconcileSummary v-if="reconcile" :reconcile="reconcile" />
      </DataState>
    </el-card>
    <el-card class="panel-card reconcile-positions" shadow="never">
      <template #header><div class="panel-title">标的对账明细 <small v-if="detail">{{ detail.allMatched ? '全部匹配' : '存在差异' }}</small></div></template>
      <DataState :loading="detailRequest.loading.value && !detail" :error="detailRequest.error.value" :empty="!detail?.rows.length && !detailRequest.loading.value && !detailRequest.error.value" empty-text="暂无标的对账明细" @retry="loadReconcile">
        <el-table v-if="detail" :data="detail.rows" border stripe row-key="code">
          <el-table-column label="标的" min-width="180"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.code }}</strong><span>{{ row.name || '--' }}</span></div></template></el-table-column>
          <el-table-column prop="quantity" label="持仓数量" min-width="130" align="right" />
          <el-table-column label="交易持仓成本" min-width="160" align="right"><template #default="{ row }"><MoneyText :value="row.positionCost" /></template></el-table-column>
          <el-table-column label="账簿成本" min-width="150" align="right"><template #default="{ row }"><MoneyText :value="row.ledgerCost" /></template></el-table-column>
          <el-table-column label="差额" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.diff" signed /></template></el-table-column>
          <el-table-column label="状态" width="110" align="center"><template #default="{ row }"><StatusTag :status="row.matched ? 'MATCHED' : 'UNMATCHED'" /></template></el-table-column>
        </el-table>
      </DataState>
    </el-card>
    <el-card v-if="reconcile?.positions.length" class="panel-card reconcile-positions" shadow="never">
      <template #header><div class="panel-title">对账持仓快照</div></template>
      <PositionTable :positions="reconcile.positions" />
    </el-card>
  </section>
</template>
