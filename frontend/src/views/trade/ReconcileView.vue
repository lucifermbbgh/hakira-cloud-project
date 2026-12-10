<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'

import { getTradeAccounts, getTradeReconcile } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import ReconcileSummary from '@/components/trade/ReconcileSummary.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'

const accountId = ref('')
const accountsRequest = useRequest(getTradeAccounts)
const reconcileRequest = useRequest(getTradeReconcile)
const accounts = computed(() => accountsRequest.data.value ?? [])
const reconcile = computed(() => reconcileRequest.data.value)

async function loadReconcile(): Promise<void> {
  await reconcileRequest.execute(accountId.value || undefined)
}

async function load(): Promise<void> {
  const accountData = await accountsRequest.execute()
  if (accountData?.length && !accountData.some((item) => item.accountId === accountId.value)) {
    accountId.value = accountData[0]?.accountId ?? ''
  }
  await loadReconcile()
}

onMounted(load)
usePolling(loadReconcile).start()
</script>

<template>
  <section>
    <PageHeader title="每日对账" description="核对交易域与会计账簿的现金、持仓成本和已实现盈亏">
      <template #extra><el-button :icon="Refresh" :loading="reconcileRequest.loading.value" @click="loadReconcile">重新核对</el-button></template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never">
      <div class="reconcile-toolbar">
        <span>模拟账户</span>
        <el-select
          v-model="accountId"
          :loading="accountsRequest.loading.value"
          placeholder="选择账户"
          style="width: 260px"
          @change="loadReconcile"
        >
          <el-option
            v-for="account in accounts"
            :key="account.accountId"
            :label="account.name + '（' + account.accountId + '）'"
            :value="account.accountId"
          />
        </el-select>
        <span v-if="accountsRequest.error.value" class="text-danger">{{ accountsRequest.error.value }}</span>
      </div>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <DataState
        :loading="reconcileRequest.loading.value && !reconcile"
        :error="reconcileRequest.error.value"
        :empty="false"
        @retry="loadReconcile"
      >
        <ReconcileSummary v-if="reconcile" :reconcile="reconcile" />
      </DataState>
    </el-card>
    <el-card v-if="reconcile?.positions.length" class="panel-card reconcile-positions" shadow="never">
      <template #header><div class="panel-title">对账持仓快照</div></template>
      <PositionTable :positions="reconcile.positions" />
    </el-card>
    <el-alert title="对账差异明细接口尚未提供；如差额不为零，请等待后端补齐明细接口。" type="info" show-icon :closable="false" class="page-notice" />
  </section>
</template>
