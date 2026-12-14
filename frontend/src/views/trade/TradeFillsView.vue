<script setup lang="ts">
import { Search } from '@element-plus/icons-vue'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getTradeFills } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const route = useRoute()
const router = useRouter()
const requestState = useRequest(getTradeFills)
const result = computed(() => requestState.data.value)
const page = ref(1)
const size = ref(20)
const code = ref('')
const side = ref('')
const dates = ref<[string, string] | null>(null)

async function load(): Promise<void> {
  await requestState.execute({
    page: page.value, size: size.value, code: code.value || undefined, side: side.value || undefined,
    fromDate: dates.value?.[0], toDate: dates.value?.[1],
  })
}

function syncQuery(): void {
  void router.replace({ name: 'TradeFills', query: {
    page: String(page.value), size: String(size.value), code: code.value || undefined, side: side.value || undefined,
    fromDate: dates.value?.[0], toDate: dates.value?.[1],
  } })
}

watch(() => route.query, (query) => {
  page.value = Math.max(1, Number(query.page) || 1)
  size.value = [10, 20, 50, 100].includes(Number(query.size)) ? Number(query.size) : 20
  code.value = typeof query.code === 'string' ? query.code : ''
  side.value = typeof query.side === 'string' ? query.side : ''
  dates.value = typeof query.fromDate === 'string' && typeof query.toDate === 'string' ? [query.fromDate, query.toDate] : null
  void load()
}, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="成交记录" description="查询真实成交流水、成交价格、数量、金额与费用" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form class="filter-form" inline @submit.prevent="syncQuery">
        <el-form-item label="标的代码"><el-input v-model="code" clearable style="width: 160px" /></el-form-item>
        <el-form-item label="方向">
          <el-select v-model="side" clearable placeholder="全部" style="width: 130px"><el-option label="买入" value="BUY" /><el-option label="卖出" value="SELL" /></el-select>
        </el-form-item>
        <el-form-item label="成交日期"><el-date-picker v-model="dates" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始" end-placeholder="结束" style="width: 250px" /></el-form-item>
        <el-form-item><el-button type="primary" :icon="Search" native-type="submit">查询</el-button></el-form-item>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="requestState.loading.value && !result" :error="requestState.error.value" :empty="!result?.items.length && !requestState.loading.value && !requestState.error.value" empty-text="没有符合条件的成交记录" @retry="load">
        <el-table :data="result?.items ?? []" border stripe row-key="fillId">
          <el-table-column prop="fillId" label="成交号" min-width="215"><template #default="{ row }"><span class="entry-id">{{ row.fillId }}</span></template></el-table-column>
          <el-table-column label="成交时间" min-width="170"><template #default="{ row }">{{ formatDateTime(row.tradeTime) }}</template></el-table-column>
          <el-table-column prop="code" label="标的" width="105" />
          <el-table-column label="方向" width="90" align="center"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
          <el-table-column label="价格" min-width="110" align="right"><template #default="{ row }"><span class="quantity-text">{{ row.price ?? '--' }}</span></template></el-table-column>
          <el-table-column prop="qty" label="数量" width="110" align="right" />
          <el-table-column label="成交金额" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column>
          <el-table-column label="佣金" min-width="110" align="right"><template #default="{ row }"><MoneyText :value="row.commission" /></template></el-table-column>
          <el-table-column label="印花税" min-width="110" align="right"><template #default="{ row }"><MoneyText :value="row.stampDuty" /></template></el-table-column>
          <el-table-column label="过户费" min-width="110" align="right"><template #default="{ row }"><MoneyText :value="row.transferFee" /></template></el-table-column>
        </el-table>
      </DataState>
      <ServerPagination v-if="result" v-model:page="page" v-model:size="size" :total="result.total" :loading="requestState.loading.value" @change="syncQuery" />
    </el-card>
  </section>
</template>
