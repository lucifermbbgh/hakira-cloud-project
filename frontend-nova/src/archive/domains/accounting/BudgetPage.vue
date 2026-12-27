<script setup lang="ts">
import Decimal from 'decimal.js'
import { onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'

import { getBudgetExecution, getBudgetVariance } from './api'
import type { BudgetItem, BudgetPage, MoneyValue } from './api'
import AccountingModule from './components/AccountingModule.vue'
import AccountingPagination from './components/AccountingPagination.vue'
import PeriodFilter from './components/PeriodFilter.vue'
import { DEFAULT_PERIOD, errorMessage, formatAmount, formatPeriod, formatSignedAmount } from './format'

defineProps<ArchiveModuleProps>()

const activeView = ref<'execution' | 'variance'>('execution')
const period = ref(DEFAULT_PERIOD)
const page = ref(1)
const size = ref(10)
const budget = ref<BudgetPage>()
const loading = ref(false)
const initialized = ref(false)
const error = ref('')
let requestId = 0

const columns: ArchiveRecordColumn<BudgetItem>[] = [
  { key: 'subject', label: '预算项目 / 会计科目', width: '30%' },
  { key: 'budgetAmount', label: '预算金额', align: 'right' }, { key: 'actualAmount', label: '实际金额', align: 'right' },
  { key: 'variance', label: '差异（实际 − 预算）', align: 'right' }, { key: 'status', label: '执行状态', align: 'center' },
]

function varianceClass(value: MoneyValue): string {
  try {
    const variance = new Decimal(value ?? 0)
    return variance.isZero() ? '' : variance.isPositive() ? 'is-negative' : 'is-positive'
  } catch {
    return ''
  }
}

async function load(): Promise<void> {
  const currentRequestId = ++requestId
  const view = activeView.value
  loading.value = true
  error.value = ''
  try {
    const result = view === 'execution'
      ? await getBudgetExecution(period.value, page.value, size.value)
      : await getBudgetVariance(period.value, page.value, size.value)
    if (currentRequestId !== requestId || activeView.value !== view) return
    budget.value = result
  } catch (reason) {
    if (currentRequestId !== requestId || activeView.value !== view) return
    budget.value = undefined
    error.value = errorMessage(reason)
  } finally {
    if (currentRequestId === requestId && activeView.value === view) {
      loading.value = false
      initialized.value = true
    }
  }
}

function search(): void {
  page.value = 1
  void load()
}

function changeView(view: 'execution' | 'variance'): void {
  activeView.value = view
  page.value = 1
  void load()
}

onMounted(load)
</script>

<template>
  <AccountingModule module-id="accounting-budget" title="预算执行与差异" kicker="ACCOUNTING / BUDGET LEDGER" description="按科目名称核对预算、实际执行和差异；分页总数与汇总金额均来自真实预算接口。">
    <PeriodFilter v-model="period" :loading="loading" submit-text="读取预算档案" @submit="search" />
    <ArchiveMetricGrid :columns="4">
      <ArchiveMetric label="预算合计" :value="formatAmount(budget?.totalBudget)" :hint="formatPeriod(budget?.period || period)" code="BUDGET" />
      <ArchiveMetric label="实际合计" :value="formatAmount(budget?.totalActual)" hint="真实执行金额" code="ACTUAL" />
      <ArchiveMetric label="差异合计" :value="formatSignedAmount(budget?.totalVariance)" hint="实际减预算" code="VARIANCE" />
      <ArchiveMetric label="预算科目" :value="budget?.total ?? 0" :hint="`第 ${page} 页 · 每页 ${size} 条`" code="SUBJECTS" />
    </ArchiveMetricGrid>
    <p class="accounting-notice">当前预算契约提供科目维度，页面以“科目名称 · 科目代码”标识预算项目；差异和超预算状态直接采用接口返回值。</p>
    <section class="archive-panel">
      <div class="accounting-tabs" role="tablist" aria-label="预算视图"><button type="button" role="tab" :aria-selected="activeView === 'execution'" :class="{ 'is-active': activeView === 'execution' }" @click="changeView('execution')">预算执行</button><button type="button" role="tab" :aria-selected="activeView === 'variance'" :class="{ 'is-active': activeView === 'variance' }" @click="changeView('variance')">预算差异</button></div>
      <div class="archive-panel__body">
        <ArchiveDataState :loading="loading" :error="error" :empty="initialized && !loading && !budget?.items.length" empty-text="当前期间没有真实预算记录" @retry="load">
          <ArchiveRecordTable :rows="budget?.items ?? []" :columns="columns" row-key="subjectCode">
            <template #cell-subject="{ row }"><div class="accounting-record-primary"><strong>{{ row.subjectName || '科目名称未返回' }}</strong><span>{{ row.subjectCode }} · {{ formatPeriod(budget?.period || period) }}</span></div></template>
            <template #cell-budgetAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.budgetAmount) }}</span></template>
            <template #cell-actualAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.actualAmount) }}</span></template>
            <template #cell-variance="{ row }"><span class="accounting-money" :class="varianceClass(row.variance)">{{ formatSignedAmount(row.variance) }}</span></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.overBudget ? 'FAIL' : 'PASS'" :label="row.overBudget ? '超预算' : '未超预算'" /></template>
          </ArchiveRecordTable>
          <AccountingPagination v-model:page="page" v-model:size="size" :total="budget?.total ?? 0" :loading="loading" @change="load" />
        </ArchiveDataState>
      </div>
    </section>
  </AccountingModule>
</template>
