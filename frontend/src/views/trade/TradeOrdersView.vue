<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getTradeOrders } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDate } from '@/utils/formatDate'
import { formatDateTime } from '@/utils/formatDateTime'

const route = useRoute()
const router = useRouter()
const requestState = useRequest(getTradeOrders)
const result = computed(() => requestState.data.value)
const page = ref(1)
const size = ref(20)

async function load(): Promise<void> {
  await requestState.execute({ page: page.value, size: size.value })
}

function syncQuery(): void {
  void router.replace({ name: 'TradeOrders', query: { page: String(page.value), size: String(size.value) } })
}

watch(() => route.query, (query) => {
  page.value = Math.max(1, Number(query.page) || 1)
  size.value = [10, 20, 50, 100].includes(Number(query.size)) ? Number(query.size) : 20
  void load()
}, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="委托记录" description="查看委托方向、数量、成交数量和最终状态" />
    <el-card class="panel-card" shadow="never">
      <DataState :loading="requestState.loading.value && !result" :error="requestState.error.value" :empty="!result?.items.length && !requestState.loading.value && !requestState.error.value" empty-text="暂无委托记录" @retry="load">
        <el-table :data="result?.items ?? []" border stripe row-key="orderId">
          <el-table-column prop="orderId" label="委托号" min-width="220"><template #default="{ row }"><span class="entry-id">{{ row.orderId }}</span></template></el-table-column>
          <el-table-column label="交易日期" min-width="130"><template #default="{ row }">{{ formatDate(row.tradeDate) }}</template></el-table-column>
          <el-table-column prop="code" label="标的" width="120" />
          <el-table-column label="方向" width="90" align="center"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
          <el-table-column prop="orderType" label="委托类型" width="120" align="center" />
          <el-table-column prop="qty" label="委托数量" min-width="130" align="right" />
          <el-table-column prop="filledQty" label="成交数量" min-width="130" align="right" />
          <el-table-column label="状态" width="120" align="center"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column label="记录时间" min-width="180"><template #default="{ row }">{{ formatDateTime(row.createTime) }}</template></el-table-column>
        </el-table>
      </DataState>
      <ServerPagination v-if="result" v-model:page="page" v-model:size="size" :total="result.total" :loading="requestState.loading.value" @change="syncQuery" />
    </el-card>
  </section>
</template>
