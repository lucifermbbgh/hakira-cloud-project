<script setup lang="ts">
import dayjs from 'dayjs'
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'
import type { TabPaneName } from 'element-plus'

import { getReportCoverage, getReportExportLogs } from '@/api/report'
import type { ReportType } from '@/api/report'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const activeTab = ref('coverage')
const reportType = ref<ReportType>('income-statement')
const period = ref(dayjs().format('YYYYMM'))
const coverageRequest = useRequest(getReportCoverage)
const coverage = computed(() => coverageRequest.data.value)
const lineFilter = ref<'all' | 'mapped' | 'unmapped'>('all')
const filteredLines = computed(() => coverage.value?.lines.filter((line) =>
  lineFilter.value === 'all' || (lineFilter.value === 'mapped' ? line.mapped : !line.mapped),
) ?? [])
const logsRequest = useRequest(getReportExportLogs)
const logs = computed(() => logsRequest.data.value)
const page = ref(1)
const size = ref(20)

async function loadCoverage(): Promise<void> { await coverageRequest.execute(reportType.value, period.value) }
async function loadLogs(): Promise<void> { await logsRequest.execute({ page: page.value, size: size.value }) }
function changeTab(name: TabPaneName): void {
  activeTab.value = String(name)
  if (activeTab.value === 'logs') void loadLogs()
}
onMounted(() => { void loadCoverage(); void loadLogs() })
</script>

<template>
  <section>
    <PageHeader title="模板覆盖与导出记录" description="查看 quant-cas-v1 正式模板覆盖情况和真实报表导出留痕">
      <template #extra><el-button :icon="Refresh" :loading="coverageRequest.loading.value || logsRequest.loading.value" @click="loadCoverage(); loadLogs()">刷新</el-button></template>
    </PageHeader>
    <el-alert title="正式模板由后端 quant-cas-v1 管理，本页不提供旧行编辑或覆盖保存。" type="info" show-icon :closable="false" class="page-notice" />
    <el-card class="panel-card" shadow="never">
      <el-tabs v-model="activeTab" @tab-change="changeTab">
        <el-tab-pane label="模板覆盖" name="coverage">
          <el-form class="filter-form" inline @submit.prevent="loadCoverage">
            <el-form-item label="报表">
              <el-select v-model="reportType" style="width: 190px"><el-option label="资产负债表" value="balance-sheet" /><el-option label="利润表" value="income-statement" /><el-option label="现金流量表" value="cash-flow" /></el-select>
            </el-form-item>
            <el-form-item label="会计期间"><el-date-picker v-model="period" type="month" value-format="YYYYMM" :clearable="false" style="width: 150px" /></el-form-item>
            <el-form-item><el-button type="primary" native-type="submit">查询覆盖</el-button></el-form-item>
          </el-form>
          <DataState :loading="coverageRequest.loading.value && !coverage" :error="coverageRequest.error.value" :empty="!coverage && !coverageRequest.loading.value && !coverageRequest.error.value" @retry="loadCoverage">
            <template v-if="coverage">
              <div class="metric-grid coverage-metrics">
                <div class="metric-card"><div class="metric-card__label">模板总行</div><div class="metric-card__value">{{ coverage.totalLines }}</div><div class="metric-card__hint">{{ coverage.sheet }} · {{ coverage.templateId }}</div></div>
                <div class="metric-card"><div class="metric-card__label">已映射行</div><div class="metric-card__value">{{ coverage.mappedLines }}</div><div class="metric-card__hint">已建立取数映射</div></div>
                <div class="metric-card"><div class="metric-card__label">未映射行</div><div class="metric-card__value">{{ coverage.unmappedLines }}</div><div class="metric-card__hint">保留空值，不伪造金额</div></div>
                <div class="metric-card"><div class="metric-card__label">实际渲染行</div><div class="metric-card__value">{{ coverage.renderedLines }}</div><div class="metric-card__hint">零填充 {{ coverage.zeroFilledLines }} 行</div></div>
              </div>
              <div class="coverage-toolbar">
                <el-radio-group v-model="lineFilter"><el-radio-button value="all">全部</el-radio-button><el-radio-button value="mapped">已映射</el-radio-button><el-radio-button value="unmapped">未映射</el-radio-button></el-radio-group>
                <span class="text-muted">{{ filteredLines.length }} 行</span>
              </div>
              <el-table :data="filteredLines" border stripe height="520" row-key="lineCode">
                <el-table-column prop="lineCode" label="行编码" width="120" />
                <el-table-column prop="lineName" label="模板项目" min-width="330" />
                <el-table-column label="映射" width="100" align="center"><template #default="{ row }"><el-tag :type="row.mapped ? 'success' : 'info'">{{ row.mapped ? '已映射' : '未映射' }}</el-tag></template></el-table-column>
                <el-table-column label="零填充" width="100" align="center"><template #default="{ row }">{{ row.zeroFilled ? '是' : '否' }}</template></el-table-column>
                <el-table-column label="金额" min-width="150" align="right"><template #default="{ row }"><MoneyText :value="row.value" signed /></template></el-table-column>
              </el-table>
            </template>
          </DataState>
        </el-tab-pane>
        <el-tab-pane label="导出记录" name="logs">
          <DataState :loading="logsRequest.loading.value && !logs" :error="logsRequest.error.value" :empty="!logs?.items.length && !logsRequest.loading.value && !logsRequest.error.value" empty-text="暂无报表导出记录" @retry="loadLogs">
            <el-table :data="logs?.items ?? []" border stripe row-key="id">
              <el-table-column label="导出时间" min-width="180"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column>
              <el-table-column prop="reportType" label="报表" min-width="150" />
              <el-table-column prop="period" label="期间" width="100" />
              <el-table-column prop="format" label="格式" width="90" align="center"><template #default="{ row }"><el-tag effect="plain">{{ row.format }}</el-tag></template></el-table-column>
              <el-table-column prop="templateId" label="模板" min-width="140"><template #default="{ row }">{{ row.templateId || '--' }}</template></el-table-column>
              <el-table-column prop="operator" label="操作人" width="110" />
              <el-table-column label="状态" width="110" align="center"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
              <el-table-column prop="ip" label="来源 IP" min-width="140" />
            </el-table>
          </DataState>
          <ServerPagination v-if="logs" v-model:page="page" v-model:size="size" :total="logs.total" :loading="logsRequest.loading.value" @change="loadLogs" />
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </section>
</template>
