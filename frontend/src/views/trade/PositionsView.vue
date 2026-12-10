<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted } from 'vue'

import { getTradePositions } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import PositionTable from '@/components/trade/PositionTable.vue'
import { usePolling } from '@/composables/usePolling'
import { useRequest } from '@/composables/useRequest'

const { data, loading, error, execute } = useRequest(getTradePositions)
const positions = computed(() => data.value ?? [])

async function load(): Promise<void> {
  await execute()
}

onMounted(load)
usePolling(load).start()
</script>

<template>
  <section>
    <PageHeader title="持仓与成本" description="展示交易域当前持仓数量与成本；每 10 秒检查一次最新数据">
      <template #extra><el-button :icon="Refresh" :loading="loading" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-alert
      title="后端暂未返回标的名称、实时价格、市值和浮动盈亏，因此本页不展示推算值。"
      type="info"
      show-icon
      :closable="false"
      class="page-notice"
    />
    <el-card class="panel-card" shadow="never">
      <DataState :loading="loading && !data" :error="error" :empty="!loading && positions.length === 0" @retry="load">
        <PositionTable :positions="positions" :loading="loading" />
      </DataState>
    </el-card>
  </section>
</template>
