<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'
import { formatAmount } from '@/utils/format'

import { searchEntries } from './api'
import type { JournalEntry } from './api'
import AccountingPagination from './components/AccountingPagination.vue'
import AccountingModule from './components/AccountingModule.vue'
import { entryStatusLabel, errorMessage, formatDate } from './format'

defineProps<ArchiveModuleProps>()

const filters = reactive({ fromDate: '', toDate: '', status: '', page: 1, size: 10 })
const rows = ref<JournalEntry[]>([])
const total = ref(0)
const loading = ref(false)
const initialized = ref(false)
const error = ref('')

const columns: ArchiveRecordColumn<JournalEntry>[] = [
  { key: 'voucher', label: '凭证与摘要', width: '32%' },
  { key: 'entryDate', label: '凭证日期', value: (row) => formatDate(row.entryDate) },
  { key: 'totalDebit', label: '借方合计', align: 'right' },
  { key: 'totalCredit', label: '贷方合计', align: 'right' },
  { key: 'status', label: '状态', align: 'center' },
]

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const result = await searchEntries({
      fromDate: filters.fromDate || undefined,
      toDate: filters.toDate || undefined,
      status: filters.status || undefined,
      page: filters.page,
      size: filters.size,
    })
    rows.value = result.items
    total.value = result.total
  } catch (reason) {
    error.value = errorMessage(reason)
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
    initialized.value = true
  }
}

function search(): void {
  filters.page = 1
  void load()
}

function reset(): void {
  filters.fromDate = ''
  filters.toDate = ''
  filters.status = ''
  filters.page = 1
  void load()
}

onMounted(load)
</script>

<template>
  <AccountingModule module-id="accounting-vouchers" title="凭证工作台" kicker="ACCOUNTING / VOUCHER ARCHIVE" description="按凭证号、摘要和日期查阅真实凭证；全部金额与状态来自网关只读接口。">
    <template #actions><button class="archive-button" type="button" :disabled="loading" @click="load">刷新档案 ↻</button></template>
    <form class="accounting-filter" @submit.prevent="search">
      <label class="accounting-field"><span>开始日期</span><input v-model="filters.fromDate" type="date" aria-label="开始日期"></label>
      <label class="accounting-field"><span>结束日期</span><input v-model="filters.toDate" type="date" aria-label="结束日期"></label>
      <label class="accounting-field"><span>凭证状态</span><select v-model="filters.status" aria-label="凭证状态"><option value="">全部状态</option><option value="DRAFT">草稿</option><option value="PENDING">待审核</option><option value="POSTED">已入账</option><option value="REVERSED">已冲销</option><option value="VOID">已作废</option></select></label>
      <button class="archive-button archive-button--primary" type="submit" :disabled="loading">查询凭证</button>
      <button class="archive-button" type="button" :disabled="loading" @click="reset">清空筛选</button>
      <small>POST /entry/search · 服务端分页</small>
    </form>
    <ArchiveMetricGrid :columns="3">
      <ArchiveMetric label="符合筛选条件的凭证" :value="total" hint="真实分页总数" code="VOUCHERS" />
      <ArchiveMetric label="当前页凭证" :value="rows.length" :hint="`第 ${filters.page} 页 · 每页 ${filters.size} 条`" code="PAGE" />
      <ArchiveMetric label="当前会计视角" value="借贷双栏" hint="按原始凭证金额呈现，不推算未返回数据" code="READ ONLY" />
    </ArchiveMetricGrid>
    <section class="archive-panel">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">JOURNAL ENTRY INDEX</span><h2>凭证档案索引</h2><p>凭证号为主索引，摘要与日期辅助定位。</p></div></header>
      <div class="archive-panel__body">
        <ArchiveDataState :loading="loading" :error="error" :empty="initialized && rows.length === 0" empty-text="当前筛选条件下没有真实凭证" @retry="load">
          <ArchiveRecordTable :rows="rows" :columns="columns" row-key="entryId" empty-text="当前筛选条件下没有真实凭证">
            <template #cell-voucher="{ row }"><div class="accounting-record-primary"><strong>{{ row.voucherNo || '未编号凭证' }}</strong><span>{{ row.description || '未填写摘要' }}</span></div></template>
            <template #cell-totalDebit="{ row }"><span class="accounting-money">{{ formatAmount(row.totalDebit) }}</span></template>
            <template #cell-totalCredit="{ row }"><span class="accounting-money">{{ formatAmount(row.totalCredit) }}</span></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="entryStatusLabel(row.status)" /></template>
          </ArchiveRecordTable>
          <AccountingPagination v-model:page="filters.page" v-model:size="filters.size" :total="total" :loading="loading" @change="load" />
        </ArchiveDataState>
      </div>
    </section>
  </AccountingModule>
</template>
