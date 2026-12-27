<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus } from '@/components/archive/ui'

import { getReportCoverage, getReportExportLogs } from './api'
import type { ReportCoverage, ReportCoverageLine, ReportExportLog, ReportType } from './api'
import AccountingModule from './components/AccountingModule.vue'
import AccountingPagination from './components/AccountingPagination.vue'
import PeriodFilter from './components/PeriodFilter.vue'
import { DEFAULT_PERIOD, errorMessage, formatDateTime, formatPeriod, formatSignedAmount, reportTypeLabel } from './format'

defineProps<ArchiveModuleProps>()

const reportType = ref<ReportType>('income-statement')
const period = ref(DEFAULT_PERIOD)
const coverage = ref<ReportCoverage>()
const coverageLoading = ref(false)
const coverageInitialized = ref(false)
const coverageError = ref('')
const lineFilter = ref<'all' | 'mapped' | 'unmapped'>('all')
const logs = ref<ReportExportLog[]>([])
const page = ref(1)
const size = ref(10)
const total = ref(0)
const logsLoading = ref(false)
const logsInitialized = ref(false)
const logsError = ref('')

const filteredLines = computed(() => coverage.value?.lines.filter((line) => lineFilter.value === 'all' || (lineFilter.value === 'mapped' ? line.mapped : !line.mapped)) ?? [])
const coverageColumns: ArchiveRecordColumn<ReportCoverageLine>[] = [
  { key: 'lineName', label: '模板项目', width: '42%' }, { key: 'lineCode', label: '行编码' },
  { key: 'mapped', label: '映射状态', align: 'center' }, { key: 'zeroFilled', label: '零填充', align: 'center' },
  { key: 'value', label: '报表金额', align: 'right' },
]
const logColumns: ArchiveRecordColumn<ReportExportLog>[] = [
  { key: 'report', label: '报表与期间', width: '26%' }, { key: 'createdAt', label: '导出时间' },
  { key: 'format', label: '格式', align: 'center' }, { key: 'operator', label: '操作人' },
  { key: 'status', label: '状态', align: 'center' }, { key: 'template', label: '模板与技术信息' },
]

async function loadCoverage(): Promise<void> {
  coverageLoading.value = true
  coverageError.value = ''
  try {
    coverage.value = await getReportCoverage(reportType.value, period.value)
  } catch (reason) {
    coverage.value = undefined
    coverageError.value = errorMessage(reason)
  } finally {
    coverageLoading.value = false
    coverageInitialized.value = true
  }
}

async function loadLogs(): Promise<void> {
  logsLoading.value = true
  logsError.value = ''
  try {
    const result = await getReportExportLogs(page.value, size.value)
    logs.value = result.items
    total.value = result.total
  } catch (reason) {
    logs.value = []
    total.value = 0
    logsError.value = errorMessage(reason)
  } finally {
    logsLoading.value = false
    logsInitialized.value = true
  }
}

onMounted(() => {
  void loadCoverage()
  void loadLogs()
})
</script>

<template>
  <AccountingModule module-id="accounting-delivery" title="模板覆盖与导出记录" kicker="ACCOUNTING / REPORT DELIVERY" description="核对正式报表模板的项目映射、真实渲染金额和历史导出留痕。">
    <PeriodFilter v-model="period" :loading="coverageLoading" submit-text="读取模板覆盖" @submit="loadCoverage">
      <label class="accounting-field"><span>财务报表</span><select v-model="reportType" aria-label="覆盖报表类型"><option value="balance-sheet">资产负债表</option><option value="income-statement">利润表</option><option value="cash-flow">现金流量表</option></select></label>
    </PeriodFilter>
    <p class="accounting-notice">覆盖明细中的未映射行保留空值；零填充与真实取数分别标识，便于审计模板交付质量。</p>
    <section class="archive-panel">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">TEMPLATE COVERAGE</span><h2>{{ reportTypeLabel(reportType) }} · 模板覆盖</h2><p>{{ coverage?.templateId || '正在读取正式模板' }} · {{ formatPeriod(coverage?.period || period) }}</p></div></header>
      <div class="archive-panel__body accounting-panel-stack">
        <ArchiveDataState :loading="coverageLoading" :error="coverageError" :empty="coverageInitialized && !coverage" empty-text="当前期间没有模板覆盖数据" @retry="loadCoverage">
          <template v-if="coverage">
            <ArchiveMetricGrid :columns="4">
              <ArchiveMetric label="模板总行" :value="coverage.totalLines" :hint="`${coverage.sheet} · ${coverage.templateId}`" code="TOTAL" />
              <ArchiveMetric label="已映射行" :value="coverage.mappedLines" hint="已建立真实取数映射" code="MAPPED" tone="success" />
              <ArchiveMetric label="未映射行" :value="coverage.unmappedLines" hint="金额保持空值" code="UNMAPPED" :tone="coverage.unmappedLines ? 'warning' : 'success'" />
              <ArchiveMetric label="实际渲染行" :value="coverage.renderedLines" :hint="`零填充 ${coverage.zeroFilledLines} 行`" code="RENDERED" />
            </ArchiveMetricGrid>
            <div class="accounting-tabs" role="group" aria-label="覆盖行筛选"><button type="button" :class="{ 'is-active': lineFilter === 'all' }" @click="lineFilter = 'all'">全部 {{ coverage.lines.length }}</button><button type="button" :class="{ 'is-active': lineFilter === 'mapped' }" @click="lineFilter = 'mapped'">已映射 {{ coverage.mappedLines }}</button><button type="button" :class="{ 'is-active': lineFilter === 'unmapped' }" @click="lineFilter = 'unmapped'">未映射 {{ coverage.unmappedLines }}</button></div>
            <ArchiveDataState :empty="filteredLines.length === 0" empty-text="当前筛选下没有模板项目">
              <ArchiveRecordTable :rows="filteredLines" :columns="coverageColumns" row-key="lineCode">
                <template #cell-lineName="{ row }"><div class="accounting-record-primary"><strong>{{ row.lineName || '未命名项目' }}</strong></div></template>
                <template #cell-lineCode="{ row }"><span class="accounting-technical">{{ row.lineCode }}</span></template>
                <template #cell-mapped="{ row }"><ArchiveStatus :status="row.mapped ? 'PASS' : 'EMPTY'" :label="row.mapped ? '已映射' : '未映射'" /></template>
                <template #cell-zeroFilled="{ row }">{{ row.zeroFilled ? '是' : '否' }}</template>
                <template #cell-value="{ row }"><span class="accounting-money">{{ formatSignedAmount(row.value) }}</span></template>
              </ArchiveRecordTable>
            </ArchiveDataState>
          </template>
        </ArchiveDataState>
      </div>
    </section>
    <section class="archive-panel">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">EXPORT AUDIT TRAIL</span><h2>报表导出留痕</h2><p>按报表名称、期间、操作人和状态查阅真实历史。</p></div><button class="archive-button" type="button" :disabled="logsLoading" @click="loadLogs">刷新记录 ↻</button></header>
      <div class="archive-panel__body">
        <ArchiveDataState :loading="logsLoading" :error="logsError" :empty="logsInitialized && logs.length === 0" empty-text="暂无真实报表导出记录" @retry="loadLogs">
          <ArchiveRecordTable :rows="logs" :columns="logColumns" row-key="id">
            <template #cell-report="{ row }"><div class="accounting-record-primary"><strong>{{ reportTypeLabel(row.reportType) }}</strong><span>会计期间 {{ formatPeriod(row.period) }}</span></div></template>
            <template #cell-createdAt="{ row }">{{ formatDateTime(row.createdAt) }}</template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
            <template #cell-template="{ row }"><div class="accounting-record-primary"><span>{{ row.templateId || '模板未记录' }}</span><small class="accounting-technical">{{ row.ip || '来源 IP 未记录' }}</small></div></template>
          </ArchiveRecordTable>
          <AccountingPagination v-model:page="page" v-model:size="size" :total="total" :loading="logsLoading" @change="loadLogs" />
        </ArchiveDataState>
      </div>
    </section>
  </AccountingModule>
</template>
