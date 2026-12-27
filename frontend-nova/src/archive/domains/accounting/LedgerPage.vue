<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable } from '@/components/archive/ui'

import { getDetailLedger, getGeneralLedger, getJournal, getSubjects } from './api'
import type { LedgerAccountItem, LedgerEntryItem, SubjectOption } from './api'
import AccountingModule from './components/AccountingModule.vue'
import LedgerEntries from './components/LedgerEntries.vue'
import PeriodFilter from './components/PeriodFilter.vue'
import { DEFAULT_PERIOD, errorMessage, formatAmount, formatPeriod } from './format'

defineProps<ArchiveModuleProps>()

type LedgerTab = 'general' | 'detail' | 'journal'

const activeTab = ref<LedgerTab>('general')
const period = ref(DEFAULT_PERIOD)
const subjects = ref<SubjectOption[]>([])
const subjectCode = ref('')
const dictionaryError = ref('')
const generalRows = ref<LedgerAccountItem[]>([])
const detailRows = ref<LedgerEntryItem[]>([])
const journalRows = ref<LedgerEntryItem[]>([])
const loading = ref(false)
const initialized = ref(false)
const error = ref('')

const selectedSubject = computed(() => subjects.value.find((item) => item.code === subjectCode.value))
const activeCount = computed(() => activeTab.value === 'general' ? generalRows.value.length : activeTab.value === 'detail' ? detailRows.value.length : journalRows.value.length)
const activeEmpty = computed(() => initialized.value && (activeTab.value === 'general' ? generalRows.value.length === 0 : activeTab.value === 'detail' ? detailRows.value.length === 0 : journalRows.value.length === 0))
const columns: ArchiveRecordColumn<LedgerAccountItem>[] = [
  { key: 'subject', label: '会计科目', width: '24%' },
  { key: 'openingDebit', label: '期初借方', align: 'right' }, { key: 'openingCredit', label: '期初贷方', align: 'right' },
  { key: 'periodDebit', label: '本期借方', align: 'right' }, { key: 'periodCredit', label: '本期贷方', align: 'right' },
  { key: 'closingDebit', label: '期末借方', align: 'right' }, { key: 'closingCredit', label: '期末贷方', align: 'right' },
]

async function loadSubjects(): Promise<void> {
  dictionaryError.value = ''
  try {
    subjects.value = await getSubjects()
    if (!subjectCode.value) subjectCode.value = subjects.value[0]?.code ?? ''
  } catch (reason) {
    subjects.value = []
    dictionaryError.value = errorMessage(reason)
  }
}

async function loadActive(): Promise<void> {
  loading.value = true
  error.value = ''
  initialized.value = false
  try {
    if (activeTab.value === 'general') generalRows.value = await getGeneralLedger(period.value)
    else if (activeTab.value === 'journal') journalRows.value = await getJournal(period.value)
    else if (subjectCode.value) detailRows.value = await getDetailLedger(subjectCode.value, period.value)
    else detailRows.value = []
  } catch (reason) {
    error.value = errorMessage(reason)
    if (activeTab.value === 'general') generalRows.value = []
    else if (activeTab.value === 'detail') detailRows.value = []
    else journalRows.value = []
  } finally {
    loading.value = false
    initialized.value = true
  }
}

function changeTab(tab: LedgerTab): void {
  activeTab.value = tab
  void loadActive()
}

onMounted(() => {
  void loadSubjects()
  void loadActive()
})
</script>

<template>
  <AccountingModule module-id="accounting-ledger" title="账簿中心" kicker="ACCOUNTING / LEDGER BOOKS" description="以会计科目和期间为主线，查阅总账、明细账与日记账的真实记录。">
    <PeriodFilter v-model="period" :loading="loading" @submit="loadActive">
      <label v-if="activeTab === 'detail'" class="accounting-field accounting-field--wide"><span>会计科目</span><select v-model="subjectCode" aria-label="明细账科目" :disabled="!subjects.length"><option value="">请选择科目</option><option v-for="subject in subjects" :key="subject.code" :value="subject.code">{{ subject.name }} · {{ subject.code }}</option></select></label>
    </PeriodFilter>
    <p v-if="dictionaryError" class="accounting-notice is-error">科目字典读取失败：{{ dictionaryError }}。总账与日记账仍可查询。</p>
    <ArchiveMetricGrid :columns="3">
      <ArchiveMetric label="当前期间" :value="formatPeriod(period)" hint="默认 2026-12，可切换" code="PERIOD" />
      <ArchiveMetric label="当前账簿" :value="activeTab === 'general' ? '总账' : activeTab === 'detail' ? '明细账' : '日记账'" :hint="activeTab === 'detail' ? (selectedSubject?.name || '请选择真实科目') : '真实接口记录'" code="BOOK" />
      <ArchiveMetric label="当前记录" :value="activeCount" :hint="activeTab === 'general' ? '个会计科目' : '条账簿分录'" code="RECORDS" />
    </ArchiveMetricGrid>
    <section class="archive-panel">
      <div class="accounting-tabs" role="tablist" aria-label="账簿类型"><button type="button" role="tab" :aria-selected="activeTab === 'general'" :class="{ 'is-active': activeTab === 'general' }" @click="changeTab('general')">总账</button><button type="button" role="tab" :aria-selected="activeTab === 'detail'" :class="{ 'is-active': activeTab === 'detail' }" @click="changeTab('detail')">明细账</button><button type="button" role="tab" :aria-selected="activeTab === 'journal'" :class="{ 'is-active': activeTab === 'journal' }" @click="changeTab('journal')">日记账</button></div>
      <div class="archive-panel__body">
        <ArchiveDataState :loading="loading" :error="error" :empty="activeEmpty" :empty-text="activeTab === 'detail' && !subjectCode ? '请选择科目后读取明细账' : '当前期间没有真实账簿记录'" @retry="loadActive">
          <ArchiveRecordTable v-if="activeTab === 'general'" :rows="generalRows" :columns="columns" row-key="subjectCode" expandable empty-text="当前期间没有总账记录">
            <template #cell-subject="{ row }"><div class="accounting-record-primary"><strong>{{ row.subjectName || '科目名称未返回' }}</strong><span>{{ row.subjectCode }} · {{ formatPeriod(period) }}</span></div></template>
            <template v-for="key in ['openingDebit', 'openingCredit', 'periodDebit', 'periodCredit', 'closingDebit', 'closingCredit']" :key="key" #[`cell-${key}`]="{ row }"><span class="accounting-money">{{ formatAmount(row[key as keyof LedgerAccountItem] as string | number | null) }}</span></template>
            <template #detail="{ row }"><LedgerEntries :items="row.entries" empty-text="该科目当前期间没有分录" /></template>
          </ArchiveRecordTable>
          <LedgerEntries v-else-if="activeTab === 'detail'" :items="detailRows" :empty-text="`${selectedSubject?.name || '当前科目'}在 ${formatPeriod(period)} 没有明细记录`" />
          <LedgerEntries v-else :items="journalRows" :empty-text="`${formatPeriod(period)} 没有日记账记录`" />
        </ArchiveDataState>
      </div>
    </section>
  </AccountingModule>
</template>
