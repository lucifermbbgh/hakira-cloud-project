<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import {
  ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable,
} from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatAmount } from '@/utils/format'

import { getDictionaryArchive } from './api'
import type {
  AuxiliaryDimensionArchive, DictionaryAccountArchive, InstrumentArchive, SubjectArchive,
} from './api'
import { balanceDirectionLabel, subjectCategoryLabel } from './labels'

defineProps<ArchiveModuleProps>()

type DictionaryTab = 'subjects' | 'dimensions' | 'instruments' | 'accounts'

const state = useRequest(getDictionaryArchive)
const activeTab = ref<DictionaryTab>('subjects')
const keyword = ref('')
const data = computed(() => state.data.value)
const subjects = computed(() => data.value?.subjects ?? [])
const dimensions = computed(() => data.value?.dimensions ?? [])
const instruments = computed(() => data.value?.instruments ?? [])
const accounts = computed(() => data.value?.accounts ?? [])
const auxiliaryValueCount = computed(() => dimensions.value.reduce((total, dimension) => total + dimension.values.length, 0))

const subjectColumns: ArchiveRecordColumn<SubjectArchive>[] = [
  { key: 'name', label: '科目中文名', width: '34%' },
  { key: 'code', label: '科目编码' },
  { key: 'category', label: '科目类别' },
  { key: 'balanceDirection', label: '余额方向', align: 'center' },
]

const dimensionColumns: ArchiveRecordColumn<AuxiliaryDimensionArchive>[] = [
  { key: 'name', label: '维度中文名', width: '25%' },
  { key: 'code', label: '维度编码' },
  { key: 'values', label: '维度值（中文名 / 编码）', width: '55%' },
]

const instrumentColumns: ArchiveRecordColumn<InstrumentArchive>[] = [
  { key: 'name', label: '标的中文名', width: '55%' },
  { key: 'code', label: '标的代码' },
]

const accountColumns: ArchiveRecordColumn<DictionaryAccountArchive>[] = [
  { key: 'name', label: '账户名称', width: '32%' },
  { key: 'accountId', label: '账户标识' },
  { key: 'cashTotal', label: '现金总额', align: 'right' },
  { key: 'cashAvailable', label: '可用现金', align: 'right' },
]

function includesKeyword(...values: Array<string | null>): boolean {
  const query = keyword.value.trim().toLocaleLowerCase()
  if (!query) return true
  return values.some((value) => value?.toLocaleLowerCase().includes(query))
}

const filteredSubjects = computed(() => subjects.value.filter((subject) => includesKeyword(subject.name, subject.code, subject.category)))
const filteredDimensions = computed(() => dimensions.value.filter((dimension) => includesKeyword(
  dimension.name, dimension.code, ...dimension.values.flatMap((value) => [value.name, value.code]),
)))
const filteredInstruments = computed(() => instruments.value.filter((instrument) => includesKeyword(instrument.name, instrument.code)))
const filteredAccounts = computed(() => accounts.value.filter((account) => includesKeyword(account.name, account.accountId)))
const currentEmptyText = computed(() => keyword.value.trim() ? '当前字典分类中没有匹配的记录' : '当前字典分类没有记录')

function load(): void {
  void state.execute()
}

onMounted(load)
</script>

<template>
  <div class="operations-module" data-testid="archive-domain-module" data-module-id="system-dictionaries">
    <ArchiveModulePage title="基础字典" kicker="SYSTEM / BUSINESS DICTIONARIES" description="集中查阅会计科目、辅助核算、交易标的与模拟账户；中文名称优先，代码用于精确定位。">
      <template #actions><button class="archive-button archive-button--primary" type="button" :disabled="state.loading.value" @click="load">{{ state.loading.value ? '正在读取' : '刷新基础字典' }} ↻</button></template>
      <ArchiveDataState :loading="state.loading.value && !data" :error="state.error.value" :empty="Boolean(data) && subjects.length + dimensions.length + instruments.length + accounts.length === 0" empty-text="当前没有基础字典记录" @retry="load">
        <div v-if="data" class="operations-stack">
          <ArchiveMetricGrid>
            <ArchiveMetric label="会计科目" code="SUBJECTS" :value="subjects.length" hint="科目名称、类别与余额方向" />
            <ArchiveMetric label="辅助核算维度" code="DIMENSIONS" :value="dimensions.length" :hint="`${auxiliaryValueCount} 个真实维度值`" />
            <ArchiveMetric label="交易标的" code="INSTRUMENTS" :value="instruments.length" hint="标的中文名与交易代码" />
            <ArchiveMetric label="模拟账户" code="ACCOUNTS" :value="accounts.length" hint="账户名称、现金与可用现金" />
          </ArchiveMetricGrid>

          <nav class="operations-tabs" aria-label="基础字典分类">
            <button type="button" :class="{ 'is-active': activeTab === 'subjects' }" @click="activeTab = 'subjects'">会计科目 <span>{{ subjects.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'dimensions' }" @click="activeTab = 'dimensions'">辅助核算 <span>{{ dimensions.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'instruments' }" @click="activeTab = 'instruments'">交易标的 <span>{{ instruments.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeTab === 'accounts' }" @click="activeTab = 'accounts'">模拟账户 <span>{{ accounts.length }}</span></button>
          </nav>

          <section class="archive-panel">
            <header class="archive-panel__header operations-dictionary-toolbar"><div><span class="archive-eyebrow">DICTIONARY INDEX</span><h2>{{ activeTab === 'subjects' ? '会计科目档案' : activeTab === 'dimensions' ? '辅助核算档案' : activeTab === 'instruments' ? '交易标的档案' : '模拟账户档案' }}</h2><p>搜索仅筛选当前已读取的真实字典，不伪造服务端分页。</p></div><label class="operations-search"><span>搜索当前分类</span><input v-model="keyword" type="search" placeholder="输入中文名或代码" aria-label="搜索当前字典分类"></label></header>
            <div class="archive-panel__body">
              <ArchiveDataState v-if="activeTab === 'subjects'" :empty="filteredSubjects.length === 0" :empty-text="currentEmptyText">
                <ArchiveRecordTable :rows="filteredSubjects" :columns="subjectColumns" row-key="code">
                  <template #cell-name="{ row }"><strong class="operations-name">{{ row.name || row.code || '未命名科目' }}</strong></template>
                  <template #cell-code="{ row }"><span class="operations-mono">{{ row.code || '--' }}</span></template>
                  <template #cell-category="{ row }">{{ subjectCategoryLabel(row.category) }}</template>
                  <template #cell-balanceDirection="{ row }">{{ balanceDirectionLabel(row.balanceDirection) }}</template>
                </ArchiveRecordTable>
              </ArchiveDataState>

              <ArchiveDataState v-else-if="activeTab === 'dimensions'" :empty="filteredDimensions.length === 0" :empty-text="currentEmptyText">
                <ArchiveRecordTable :rows="filteredDimensions" :columns="dimensionColumns" row-key="code">
                  <template #cell-name="{ row }"><strong class="operations-name">{{ row.name || row.code || '未命名维度' }}</strong><small class="operations-secondary">{{ row.values.length }} 个维度值</small></template>
                  <template #cell-code="{ row }"><span class="operations-mono">{{ row.code || '--' }}</span></template>
                  <template #cell-values="{ row }"><div v-if="row.values.length" class="operations-value-list"><span v-for="value in row.values" :key="value.code"><strong>{{ value.name || value.code }}</strong><small>{{ value.code }}</small></span></div><span v-else class="operations-secondary">该维度没有维度值</span></template>
                </ArchiveRecordTable>
              </ArchiveDataState>

              <ArchiveDataState v-else-if="activeTab === 'instruments'" :empty="filteredInstruments.length === 0" :empty-text="currentEmptyText">
                <ArchiveRecordTable :rows="filteredInstruments" :columns="instrumentColumns" row-key="code">
                  <template #cell-name="{ row }"><strong class="operations-name">{{ row.name || row.code || '未命名标的' }}</strong></template>
                  <template #cell-code="{ row }"><span class="operations-mono">{{ row.code || '--' }}</span></template>
                </ArchiveRecordTable>
              </ArchiveDataState>

              <ArchiveDataState v-else :empty="filteredAccounts.length === 0" :empty-text="currentEmptyText">
                <ArchiveRecordTable :rows="filteredAccounts" :columns="accountColumns" row-key="accountId">
                  <template #cell-name="{ row }"><strong class="operations-name">{{ row.name || row.accountId || '未命名账户' }}</strong></template>
                  <template #cell-accountId="{ row }"><span class="operations-mono">{{ row.accountId || '--' }}</span></template>
                  <template #cell-cashTotal="{ row }"><span class="operations-money">¥ {{ formatAmount(row.cashTotal) }}</span></template>
                  <template #cell-cashAvailable="{ row }"><span class="operations-money">¥ {{ formatAmount(row.cashAvailable) }}</span></template>
                </ArchiveRecordTable>
              </ArchiveDataState>
            </div>
          </section>
        </div>
      </ArchiveDataState>
    </ArchiveModulePage>
  </div>
</template>
