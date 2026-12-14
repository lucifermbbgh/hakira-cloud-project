<script setup lang="ts">
import dayjs from 'dayjs'
import { Download, Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import type { TabPaneName } from 'element-plus'
import { useRouter } from 'vue-router'

import { exportReport, getBalanceSheet, getCashFlowStatement, getIncomeStatement, renderReport } from '@/api/report'
import type { ReportType } from '@/api/report'
import { getErrorMessage } from '@/api/result'
import StatementTable from '@/components/accounting/StatementTable.vue'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'
import { downloadBlob } from '@/utils/downloadBlob'

type ReportTab = 'balance' | 'income' | 'cash'
interface StatementRow { label: string; value?: number | string; emphasize?: boolean }

const activeTab = ref<ReportTab>('balance')
const router = useRouter()
const period = ref(dayjs().format('YYYYMM'))
const exporting = ref(false)
const rendering = ref(false)
const balanceRequest = useRequest(getBalanceSheet)
const incomeRequest = useRequest(getIncomeStatement)
const cashRequest = useRequest(getCashFlowStatement)
const activeReportType = computed<ReportType>(() => {
  if (activeTab.value === 'income') return 'income-statement'
  if (activeTab.value === 'cash') return 'cash-flow'
  return 'balance-sheet'
})

const incomeRows = computed<StatementRow[]>(() => {
  const data = incomeRequest.data.value
  if (!data) return []
  return [
    { label: '一、营业收入', value: data.operatingRevenue },
    { label: '减：营业成本', value: data.operatingCost },
    { label: '税金及附加', value: data.taxSurcharge },
    { label: '销售费用', value: data.sellingExpense },
    { label: '管理费用', value: data.adminExpense },
    { label: '财务费用', value: data.financeExpense },
    { label: '加：投资收益', value: data.investmentIncome },
    { label: '二、营业利润', value: data.operatingProfit, emphasize: true },
    { label: '加：营业外收入', value: data.nonOperatingIncome },
    { label: '减：营业外支出', value: data.nonOperatingExpense },
    { label: '三、利润总额', value: data.totalProfit, emphasize: true },
    { label: '减：所得税费用', value: data.incomeTax },
    { label: '四、净利润', value: data.netProfit, emphasize: true },
  ]
})

const cashRows = computed<StatementRow[]>(() => {
  const data = cashRequest.data.value
  if (!data) return []
  return [
    { label: '经营活动现金流入', value: data.operatingInflow },
    { label: '经营活动现金流出', value: data.operatingOutflow },
    { label: '经营活动产生的现金流量净额', value: data.operatingNet, emphasize: true },
    { label: '投资活动现金流入', value: data.investingInflow },
    { label: '投资活动现金流出', value: data.investingOutflow },
    { label: '投资活动产生的现金流量净额', value: data.investingNet, emphasize: true },
    { label: '筹资活动现金流入', value: data.financingInflow },
    { label: '筹资活动现金流出', value: data.financingOutflow },
    { label: '筹资活动产生的现金流量净额', value: data.financingNet, emphasize: true },
    { label: '现金及现金等价物净增加额', value: data.netIncrease, emphasize: true },
  ]
})

async function loadActive(): Promise<void> {
  if (!period.value) {
    ElMessage.warning('请选择会计期间')
    return
  }
  if (activeTab.value === 'balance') await balanceRequest.execute(period.value)
  else if (activeTab.value === 'income') await incomeRequest.execute(period.value)
  else await cashRequest.execute(period.value)
}

function changeTab(name: TabPaneName): void {
  activeTab.value = name as ReportTab
  void loadActive()
}

function statementRowClass({ row }: { row: StatementRow }): string {
  return row.emphasize ? 'statement-emphasize' : ''
}

async function handleExport(): Promise<void> {
  if (!period.value) {
    ElMessage.warning('请选择会计期间')
    return
  }
  exporting.value = true
  try {
    const blob = await exportReport(activeReportType.value, period.value)
    downloadBlob(blob, `${activeReportType.value}-${period.value}.csv`)
    ElMessage.success('CSV 报表导出成功')
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    exporting.value = false
  }
}

async function handleRender(): Promise<void> {
  if (!period.value) {
    ElMessage.warning('请选择会计期间')
    return
  }
  rendering.value = true
  try {
    const blob = await renderReport(activeReportType.value, period.value)
    downloadBlob(blob, `${activeReportType.value}-${period.value}.xlsx`)
    ElMessage.success('XLSX 报表导出成功')
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    rendering.value = false
  }
}

onMounted(loadActive)
</script>

<template>
  <section>
    <PageHeader title="报表中心" description="按会计期间查看资产负债表、利润表和现金流量表">
      <template #extra>
        <el-button @click="router.push({ name: 'ReportDelivery' })">模板与导出</el-button>
        <el-button :icon="Download" :loading="exporting" @click="handleExport">导出 CSV</el-button>
        <el-button type="primary" :icon="Download" :loading="rendering" @click="handleRender">导出 XLSX</el-button>
      </template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never">
      <div class="report-filter">
        <el-form inline @submit.prevent="loadActive">
          <el-form-item label="会计期间">
            <el-date-picker v-model="period" type="month" value-format="YYYYMM" placeholder="YYYYMM" :clearable="false" style="width: 160px" />
          </el-form-item>
          <el-form-item><el-button type="primary" :icon="Search" native-type="submit">查询报表</el-button></el-form-item>
        </el-form>
        <span class="text-muted">当前接口未提供同比、环比数据</span>
      </div>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <el-tabs v-model="activeTab" @tab-change="changeTab">
        <el-tab-pane label="资产负债表" name="balance">
          <DataState :loading="balanceRequest.loading.value && !balanceRequest.data.value" :error="balanceRequest.error.value" :empty="false" @retry="loadActive">
            <template v-if="balanceRequest.data.value">
              <div class="statement-heading">
                <div><strong>资产负债表</strong><span>期间：{{ balanceRequest.data.value.period || period }}</span></div>
                <el-tag :type="balanceRequest.data.value.balanced ? 'success' : 'danger'">{{ balanceRequest.data.value.balanced ? '资产 = 负债 + 所有者权益' : '报表不平衡' }}</el-tag>
              </div>
              <div class="balance-totals">
                <div><span>资产总计</span><MoneyText :value="balanceRequest.data.value.totalAssets" /></div>
                <div><span>负债合计</span><MoneyText :value="balanceRequest.data.value.totalLiabilities" /></div>
                <div><span>所有者权益合计</span><MoneyText :value="balanceRequest.data.value.totalEquity" /></div>
              </div>
              <div class="balance-sections">
                <section><h3>资产</h3><StatementTable :items="balanceRequest.data.value.assets ?? []" /></section>
                <section><h3>负债</h3><StatementTable :items="balanceRequest.data.value.liabilities ?? []" /></section>
                <section><h3>所有者权益</h3><StatementTable :items="balanceRequest.data.value.equity ?? []" /></section>
              </div>
            </template>
          </DataState>
        </el-tab-pane>
        <el-tab-pane label="利润表" name="income">
          <DataState :loading="incomeRequest.loading.value && !incomeRequest.data.value" :error="incomeRequest.error.value" :empty="!incomeRequest.loading.value && incomeRows.length === 0" @retry="loadActive">
            <div class="statement-heading"><div><strong>利润表</strong><span>期间：{{ incomeRequest.data.value?.period || period }}</span></div></div>
            <el-table :data="incomeRows" stripe :row-class-name="statementRowClass">
              <el-table-column prop="label" label="项目" min-width="320" />
              <el-table-column label="本期金额" min-width="180" align="right"><template #default="{ row }"><MoneyText :value="row.value" /></template></el-table-column>
            </el-table>
          </DataState>
        </el-tab-pane>
        <el-tab-pane label="现金流量表" name="cash">
          <DataState :loading="cashRequest.loading.value && !cashRequest.data.value" :error="cashRequest.error.value" :empty="!cashRequest.loading.value && cashRows.length === 0" @retry="loadActive">
            <div class="statement-heading"><div><strong>现金流量表</strong><span>期间：{{ cashRequest.data.value?.period || period }}</span></div></div>
            <el-table :data="cashRows" stripe :row-class-name="statementRowClass">
              <el-table-column prop="label" label="项目" min-width="320" />
              <el-table-column label="本期金额" min-width="180" align="right"><template #default="{ row }"><MoneyText :value="row.value" /></template></el-table-column>
            </el-table>
          </DataState>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </section>
</template>
