<script setup lang="ts">
import dayjs from 'dayjs'
import { Search } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import type { TabPaneName } from 'element-plus'

import { getBudgetExecution, getBudgetVariance } from '@/api/report'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import { useRequest } from '@/composables/useRequest'

const activeTab = ref<'execution' | 'variance'>('execution')
const period = ref(dayjs().format('YYYYMM'))
const page = ref(1)
const size = ref(20)
const requestState = useRequest(async () => activeTab.value === 'execution'
  ? getBudgetExecution(period.value, page.value, size.value)
  : getBudgetVariance(period.value, page.value, size.value))
const budget = computed(() => requestState.data.value)

async function load(): Promise<void> { await requestState.execute() }
function query(): void { page.value = 1; void load() }
function changeTab(name: TabPaneName): void {
  activeTab.value = name as 'execution' | 'variance'
  page.value = 1
  void load()
}
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="预算执行" description="按会计期间查看科目预算、实际执行和差异；全部金额来自真实分页接口" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent="query">
        <el-form-item label="会计期间"><el-date-picker v-model="period" type="month" value-format="YYYYMM" :clearable="false" style="width: 160px" /></el-form-item>
        <el-form-item><el-button type="primary" :icon="Search" native-type="submit">查询预算</el-button></el-form-item>
      </el-form>
    </el-card>
    <template v-if="budget">
      <div class="metric-grid budget-metrics">
        <div class="metric-card"><div class="metric-card__label">预算合计</div><div class="metric-card__value"><MoneyText :value="budget.totalBudget" /></div></div>
        <div class="metric-card"><div class="metric-card__label">实际合计</div><div class="metric-card__value"><MoneyText :value="budget.totalActual" /></div></div>
        <div class="metric-card"><div class="metric-card__label">差异合计</div><div class="metric-card__value"><MoneyText :value="budget.totalVariance" signed /></div></div>
      </div>
    </template>
    <el-card class="panel-card" shadow="never">
      <el-tabs v-model="activeTab" @tab-change="changeTab">
        <el-tab-pane label="预算执行" name="execution" />
        <el-tab-pane label="预算差异" name="variance" />
      </el-tabs>
      <DataState :loading="requestState.loading.value && !budget" :error="requestState.error.value" :empty="!budget?.items?.length && !requestState.loading.value && !requestState.error.value" empty-text="当前期间没有预算数据" @retry="load">
        <el-table :data="budget?.items ?? []" border stripe row-key="subjectCode">
          <el-table-column label="科目" min-width="220"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.subjectCode || '--' }}</strong><span>{{ row.subjectName || '--' }}</span></div></template></el-table-column>
          <el-table-column label="预算金额" min-width="170" align="right"><template #default="{ row }"><MoneyText :value="row.budgetAmount" /></template></el-table-column>
          <el-table-column label="实际金额" min-width="170" align="right"><template #default="{ row }"><MoneyText :value="row.actualAmount" /></template></el-table-column>
          <el-table-column label="差异" min-width="170" align="right"><template #default="{ row }"><MoneyText :value="row.variance" signed /></template></el-table-column>
          <el-table-column label="执行状态" width="120" align="center"><template #default="{ row }"><el-tag :type="row.overBudget ? 'danger' : 'success'">{{ row.overBudget ? '超预算' : '未超预算' }}</el-tag></template></el-table-column>
        </el-table>
      </DataState>
      <ServerPagination v-if="budget" v-model:page="page" v-model:size="size" :total="budget.total ?? 0" :loading="requestState.loading.value" @change="load" />
    </el-card>
  </section>
</template>
