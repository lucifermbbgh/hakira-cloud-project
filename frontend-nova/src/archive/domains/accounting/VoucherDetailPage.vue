<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDetailItem, ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'

import { getEntry, searchEntries } from './api'
import type { EntryLine, JournalEntry } from './api'
import AccountingModule from './components/AccountingModule.vue'
import { entryStatusLabel, errorMessage, formatAmount, formatDate } from './format'

defineProps<ArchiveModuleProps>()

const entries = ref<JournalEntry[]>([])
const selectedId = ref('')
const detail = ref<JournalEntry>()
const listLoading = ref(false)
const detailLoading = ref(false)
const initialized = ref(false)
const listError = ref('')
const detailError = ref('')
let detailRequestId = 0

const title = computed(() => detail.value
  ? `${detail.value.voucherNo || '未编号凭证'} · ${detail.value.description || formatDate(detail.value.entryDate)}`
  : '凭证详情')
const facts = computed<ArchiveDetailItem[]>(() => detail.value ? [
  { label: '凭证日期', value: formatDate(detail.value.entryDate) },
  { label: '业务摘要', value: detail.value.description || '未填写摘要' },
  { label: '分录行数', value: `${detail.value.entries.length} 行` },
  { label: '凭证 ID（技术索引）', value: detail.value.entryId, copy: true, mono: true },
] : [])
const columns: ArchiveRecordColumn<EntryLine>[] = [
  { key: 'account', label: '会计科目', width: '25%' },
  { key: 'description', label: '分录摘要', value: (row) => row.description || detail.value?.description || '--' },
  { key: 'debitAmount', label: '借方金额', align: 'right' },
  { key: 'creditAmount', label: '贷方金额', align: 'right' },
  { key: 'aux', label: '辅助核算' },
]

async function loadDetail(entryId: string): Promise<void> {
  const requestId = ++detailRequestId
  if (!entryId) {
    detail.value = undefined
    detailLoading.value = false
    detailError.value = ''
    return
  }
  detailLoading.value = true
  detailError.value = ''
  try {
    const result = await getEntry(entryId)
    if (requestId !== detailRequestId || selectedId.value !== entryId) return
    detail.value = result
  } catch (reason) {
    if (requestId !== detailRequestId || selectedId.value !== entryId) return
    detail.value = undefined
    detailError.value = errorMessage(reason)
  } finally {
    if (requestId === detailRequestId && selectedId.value === entryId) detailLoading.value = false
  }
}

async function selectEntry(item: JournalEntry): Promise<void> {
  selectedId.value = item.entryId
  await loadDetail(item.entryId)
}

async function load(): Promise<void> {
  detailRequestId += 1
  detailLoading.value = false
  listLoading.value = true
  listError.value = ''
  try {
    const result = await searchEntries({ page: 1, size: 20 })
    entries.value = result.items.filter((item) => item.entryId)
    const selected = entries.value.find((item) => item.entryId === selectedId.value) ?? entries.value[0]
    selectedId.value = selected?.entryId ?? ''
    detail.value = undefined
    if (selected) await loadDetail(selected.entryId)
  } catch (reason) {
    entries.value = []
    detail.value = undefined
    listError.value = errorMessage(reason)
  } finally {
    listLoading.value = false
    initialized.value = true
  }
}

onMounted(load)
</script>

<template>
  <AccountingModule module-id="accounting-voucher-detail" :title="title" kicker="ACCOUNTING / VOUCHER DOSSIER" :description="detail ? `凭证日期 ${formatDate(detail.entryDate)} · 完整会计分录与辅助核算档案` : '从真实凭证索引读取第一张凭证，可切换查看完整分录。'">
    <template #actions><button class="archive-button" type="button" :disabled="listLoading || detailLoading" @click="load">刷新档案 ↻</button></template>
    <ArchiveDataState :loading="listLoading" :error="listError" :empty="initialized && entries.length === 0" empty-text="暂无可读取的真实凭证" @retry="load">
      <div class="accounting-two-column">
        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">FIRST PAGE / 20 RECORDS</span><h2>选择凭证</h2><p>按凭证号、日期与摘要定位。</p></div></header>
          <div class="accounting-selector">
            <button v-for="item in entries" :key="item.entryId" type="button" :class="{ 'is-active': item.entryId === selectedId }" @click="selectEntry(item)">
              <strong>{{ item.voucherNo || '未编号凭证' }}</strong><span>{{ item.description || '未填写摘要' }}</span><small>{{ formatDate(item.entryDate) }}</small>
            </button>
          </div>
        </section>
        <div class="accounting-panel-stack">
          <ArchiveDataState :loading="detailLoading" :error="detailError" :empty="!detail && !detailLoading" empty-text="请选择一张凭证" @retry="loadDetail(selectedId)">
            <template v-if="detail">
              <ArchiveMetricGrid :columns="3">
                <ArchiveMetric label="借方合计" :value="formatAmount(detail.totalDebit)" hint="凭证原始借方金额" code="DEBIT" />
                <ArchiveMetric label="贷方合计" :value="formatAmount(detail.totalCredit)" hint="凭证原始贷方金额" code="CREDIT" />
                <ArchiveMetric label="凭证状态" :value="entryStatusLabel(detail.status)" :hint="`${detail.entries.length} 行真实分录`" code="STATUS" />
              </ArchiveMetricGrid>
              <section class="archive-panel">
                <header class="archive-panel__header"><div><span class="archive-eyebrow">VOUCHER HEADER</span><h2>凭证头</h2></div><ArchiveStatus :status="detail.status" :label="entryStatusLabel(detail.status)" /></header>
                <div class="archive-panel__body"><ArchiveDetailGrid :items="facts" /></div>
              </section>
              <section class="archive-panel">
                <header class="archive-panel__header"><div><span class="archive-eyebrow">DEBIT / CREDIT LINES</span><h2>会计分录</h2><p>科目名称优先，借贷金额分列。</p></div></header>
                <div class="archive-panel__body">
                  <ArchiveDataState :empty="detail.entries.length === 0" empty-text="该凭证未返回会计分录">
                    <ArchiveRecordTable :rows="detail.entries" :columns="columns" row-key="lineNumber">
                      <template #cell-account="{ row }"><div class="accounting-record-primary"><strong>{{ row.accountName || '科目名称未返回' }}</strong><span>{{ row.accountCode || '无科目代码' }}</span></div></template>
                      <template #cell-debitAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.debitAmount) }}</span></template>
                      <template #cell-creditAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.creditAmount) }}</span></template>
                      <template #cell-aux="{ row }"><div v-if="row.aux.length" class="accounting-aux-list"><span v-for="aux in row.aux" :key="`${aux.dimensionCode}-${aux.valueCode}`">{{ aux.dimensionName || aux.dimensionCode }}：{{ aux.valueName || aux.valueCode }}</span></div><span v-else>--</span></template>
                    </ArchiveRecordTable>
                  </ArchiveDataState>
                </div>
              </section>
            </template>
          </ArchiveDataState>
        </div>
      </div>
    </ArchiveDataState>
  </AccountingModule>
</template>
