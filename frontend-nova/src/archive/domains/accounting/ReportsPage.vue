<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveStatus } from '@/components/archive/ui'

import { getBalanceSheet, getCashFlowStatement, getIncomeStatement } from './api'
import type { BalanceSheet, CashFlowStatement, IncomeStatement, MoneyValue } from './api'
import AccountingModule from './components/AccountingModule.vue'
import PeriodFilter from './components/PeriodFilter.vue'
import { DEFAULT_PERIOD, errorMessage, formatAmount, formatPeriod } from './format'

defineProps<ArchiveModuleProps>()

type ReportTab = 'balance' | 'income' | 'cash'
interface StatementRow { label: string; value: MoneyValue; emphasize?: boolean }

const activeTab = ref<ReportTab>('balance')
const period = ref(DEFAULT_PERIOD)
const balance = ref<BalanceSheet>()
const income = ref<IncomeStatement>()
const cash = ref<CashFlowStatement>()
const loading = ref(false)
const initialized = ref(false)
const error = ref('')

const incomeRows = computed<StatementRow[]>(() => income.value ? [
  { label: '一、营业收入', value: income.value.operatingRevenue },
  { label: '减：营业成本', value: income.value.operatingCost },
  { label: '税金及附加', value: income.value.taxSurcharge },
  { label: '销售费用', value: income.value.sellingExpense },
  { label: '管理费用', value: income.value.adminExpense },
  { label: '财务费用', value: income.value.financeExpense },
  { label: '加：投资收益', value: income.value.investmentIncome },
  { label: '二、营业利润', value: income.value.operatingProfit, emphasize: true },
  { label: '加：营业外收入', value: income.value.nonOperatingIncome },
  { label: '减：营业外支出', value: income.value.nonOperatingExpense },
  { label: '三、利润总额', value: income.value.totalProfit, emphasize: true },
  { label: '减：所得税费用', value: income.value.incomeTax },
  { label: '四、净利润', value: income.value.netProfit, emphasize: true },
] : [])
const cashRows = computed<StatementRow[]>(() => cash.value ? [
  { label: '经营活动现金流入', value: cash.value.operatingInflow },
  { label: '经营活动现金流出', value: cash.value.operatingOutflow },
  { label: '经营活动产生的现金流量净额', value: cash.value.operatingNet, emphasize: true },
  { label: '投资活动现金流入', value: cash.value.investingInflow },
  { label: '投资活动现金流出', value: cash.value.investingOutflow },
  { label: '投资活动产生的现金流量净额', value: cash.value.investingNet, emphasize: true },
  { label: '筹资活动现金流入', value: cash.value.financingInflow },
  { label: '筹资活动现金流出', value: cash.value.financingOutflow },
  { label: '筹资活动产生的现金流量净额', value: cash.value.financingNet, emphasize: true },
  { label: '现金及现金等价物净增加额', value: cash.value.netIncrease, emphasize: true },
] : [])

async function load(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    const [balanceData, incomeData, cashData] = await Promise.all([
      getBalanceSheet(period.value), getIncomeStatement(period.value), getCashFlowStatement(period.value),
    ])
    balance.value = balanceData
    income.value = incomeData
    cash.value = cashData
  } catch (reason) {
    error.value = errorMessage(reason)
    balance.value = undefined
    income.value = undefined
    cash.value = undefined
  } finally {
    loading.value = false
    initialized.value = true
  }
}

onMounted(load)
</script>

<template>
  <AccountingModule module-id="accounting-reports" title="财务报表中心" kicker="ACCOUNTING / FINANCIAL STATEMENTS" description="同一会计期间并列读取资产负债表、利润表和现金流量表，项目名称与金额均来自真实报表接口。">
    <PeriodFilter v-model="period" :loading="loading" submit-text="读取三张报表" @submit="load" />
    <ArchiveMetricGrid :columns="3">
      <ArchiveMetric label="资产总计" :value="formatAmount(balance?.totalAssets)" :hint="`${formatPeriod(balance?.period || period)} · 资产负债表`" code="ASSETS" />
      <ArchiveMetric label="净利润" :value="formatAmount(income?.netProfit)" :hint="`${formatPeriod(income?.period || period)} · 利润表`" code="NET PROFIT" />
      <ArchiveMetric label="现金净增加额" :value="formatAmount(cash?.netIncrease)" :hint="`${formatPeriod(cash?.period || period)} · 现金流量表`" code="CASH FLOW" />
    </ArchiveMetricGrid>
    <section class="archive-panel">
      <div class="accounting-tabs" role="tablist" aria-label="财务报表"><button type="button" role="tab" :aria-selected="activeTab === 'balance'" :class="{ 'is-active': activeTab === 'balance' }" @click="activeTab = 'balance'">资产负债表</button><button type="button" role="tab" :aria-selected="activeTab === 'income'" :class="{ 'is-active': activeTab === 'income' }" @click="activeTab = 'income'">利润表</button><button type="button" role="tab" :aria-selected="activeTab === 'cash'" :class="{ 'is-active': activeTab === 'cash' }" @click="activeTab = 'cash'">现金流量表</button></div>
      <ArchiveDataState :loading="loading" :error="error" :empty="initialized && !balance && !income && !cash" empty-text="当前期间没有可读取的报表" @retry="load">
        <template v-if="activeTab === 'balance' && balance">
          <div class="accounting-statement-heading"><div><h2>资产负债表</h2><p>会计期间 {{ formatPeriod(balance.period || period) }}</p></div><ArchiveStatus :status="balance.balanced ? 'PASS' : 'FAIL'" :label="balance.balanced ? '资产 = 负债 + 所有者权益' : '报表不平衡'" /></div>
          <div class="accounting-statement-grid">
            <section><h3>资产 · 总计 {{ formatAmount(balance.totalAssets) }}</h3><table class="accounting-mini-table"><thead><tr><th>项目名称</th><th>期末金额</th></tr></thead><tbody><tr v-for="item in balance.assets" :key="`asset-${item.subjectCode}`"><td>{{ item.subjectName || item.subjectCode }}<br><small class="accounting-technical">{{ item.subjectCode }}</small></td><td class="accounting-money">{{ formatAmount(item.amount) }}</td></tr></tbody></table><div v-if="!balance.assets.length" class="accounting-mini-empty">无资产项目</div></section>
            <section><h3>负债 · 合计 {{ formatAmount(balance.totalLiabilities) }}</h3><table class="accounting-mini-table"><thead><tr><th>项目名称</th><th>期末金额</th></tr></thead><tbody><tr v-for="item in balance.liabilities" :key="`liability-${item.subjectCode}`"><td>{{ item.subjectName || item.subjectCode }}<br><small class="accounting-technical">{{ item.subjectCode }}</small></td><td class="accounting-money">{{ formatAmount(item.amount) }}</td></tr></tbody></table><div v-if="!balance.liabilities.length" class="accounting-mini-empty">无负债项目</div></section>
            <section><h3>所有者权益 · 合计 {{ formatAmount(balance.totalEquity) }}</h3><table class="accounting-mini-table"><thead><tr><th>项目名称</th><th>期末金额</th></tr></thead><tbody><tr v-for="item in balance.equity" :key="`equity-${item.subjectCode}`"><td>{{ item.subjectName || item.subjectCode }}<br><small class="accounting-technical">{{ item.subjectCode }}</small></td><td class="accounting-money">{{ formatAmount(item.amount) }}</td></tr></tbody></table><div v-if="!balance.equity.length" class="accounting-mini-empty">无权益项目</div></section>
          </div>
        </template>
        <template v-else-if="activeTab === 'income' && income">
          <div class="accounting-statement-heading"><div><h2>利润表</h2><p>会计期间 {{ formatPeriod(income.period || period) }}</p></div></div>
          <div class="accounting-table-wrap"><table class="accounting-mini-table"><thead><tr><th>利润表项目</th><th>本期金额</th></tr></thead><tbody><tr v-for="row in incomeRows" :key="row.label" :class="{ 'is-emphasized': row.emphasize }"><td>{{ row.label }}</td><td class="accounting-money">{{ formatAmount(row.value) }}</td></tr></tbody></table></div>
        </template>
        <template v-else-if="activeTab === 'cash' && cash">
          <div class="accounting-statement-heading"><div><h2>现金流量表</h2><p>会计期间 {{ formatPeriod(cash.period || period) }}</p></div></div>
          <div class="accounting-table-wrap"><table class="accounting-mini-table"><thead><tr><th>现金流量项目</th><th>本期金额</th></tr></thead><tbody><tr v-for="row in cashRows" :key="row.label" :class="{ 'is-emphasized': row.emphasize }"><td>{{ row.label }}</td><td class="accounting-money">{{ formatAmount(row.value) }}</td></tr></tbody></table></div>
        </template>
      </ArchiveDataState>
    </section>
  </AccountingModule>
</template>
