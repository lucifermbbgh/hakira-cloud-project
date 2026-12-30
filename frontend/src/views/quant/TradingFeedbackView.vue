<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

import { getBrinsonAttribution, getPortfolioEvaluation, getTcaSummary } from '@/api/evaluation'
import { getFeedbackFactorEvidence, getFeedbackReviews, getFeedbackSummary } from '@/api/feedback'
import type { FeedbackSummary } from '@/api/feedback'
import type { QuantRule } from '@/api/quant'
import BrinsonAttributionPanel from '@/components/feedback/BrinsonAttributionPanel.vue'
import FactorValidationAlert from '@/components/feedback/FactorValidationAlert.vue'
import FeedbackGatePanel from '@/components/feedback/FeedbackGatePanel.vue'
import FeedbackSourceDrawer from '@/components/feedback/FeedbackSourceDrawer.vue'
import FeedbackSummaryCard from '@/components/feedback/FeedbackSummaryCard.vue'
import PortfolioEvaluationPanel from '@/components/feedback/PortfolioEvaluationPanel.vue'
import TcaSummaryPanel from '@/components/feedback/TcaSummaryPanel.vue'
import DataState from '@/components/common/DataState.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const props = defineProps<{ rules: QuantRule[] }>()
const route = useRoute()
const accountStore = useTradeAccountStore()
const accountId = ref(typeof route.query.accountId === 'string' ? route.query.accountId : 'SIM-QTEST-01')
const stockCode = ref('600285')
const fromDate = ref(typeof route.query.fromDate === 'string' ? route.query.fromDate : dayjs().startOf('month').format('YYYY-MM-DD'))
const asOfDate = ref(typeof route.query.asOfDate === 'string' ? route.query.asOfDate : dayjs().format('YYYY-MM-DD'))
const allowedTabs = ['feedback', 'evaluation', 'brinson', 'tca', 'gate']
const activeTab = ref(typeof route.query.tab === 'string' && allowedTabs.includes(route.query.tab) ? route.query.tab : 'feedback')
const stockState = useRequest(getFeedbackSummary)
const medState = useRequest(getFeedbackSummary)
const bankState = useRequest(getFeedbackSummary)
const evaluationState = useRequest(getPortfolioEvaluation)
const brinsonState = useRequest(getBrinsonAttribution)
const tcaState = useRequest(getTcaSummary)
const factorState = useRequest(getFeedbackFactorEvidence)
const sourceState = useRequest(getFeedbackReviews)
const sourceSummary = ref<FeedbackSummary>()
const sourceVisible = ref(false)
const sourceReviews = computed(() => sourceState.data.value?.items ?? [])
const rangeError = computed(() => fromDate.value && asOfDate.value && dayjs(asOfDate.value).isBefore(dayjs(fromDate.value), 'day') ? '反馈 / 评价 asOf 不能早于评价起点' : '')

function feedbackParams(scopeType: 'STOCK' | 'INDUSTRY', scopeId: string) {
  return { accountId: accountId.value, scopeType, scopeId, asOf: asOfDate.value, window: 20 as const }
}
async function loadActivePanel(): Promise<void> {
  if (!accountId.value || !fromDate.value || !asOfDate.value || rangeError.value) return
  if (activeTab.value === 'evaluation') await evaluationState.execute({ accountId: accountId.value, fromDate: fromDate.value, toDate: asOfDate.value, benchmarkCode: 'IDX-000300', riskFreeRate: 0 })
  else if (activeTab.value === 'brinson') await brinsonState.execute({ accountId: accountId.value, fromDate: fromDate.value, toDate: asOfDate.value })
  else if (activeTab.value === 'tca') await tcaState.execute({ accountId: accountId.value, fromDate: fromDate.value, toDate: asOfDate.value, asOf: asOfDate.value })
}
async function load(): Promise<void> {
  if (!accountId.value || !fromDate.value || !asOfDate.value || rangeError.value) return
  await Promise.all([
    stockState.execute(feedbackParams('STOCK', stockCode.value)),
    medState.execute(feedbackParams('INDUSTRY', 'SW21-MED')),
    bankState.execute(feedbackParams('INDUSTRY', 'SW21-BANK')),
    factorState.execute(),
  ])
  await loadActivePanel()
}
watch(activeTab, () => { void loadActivePanel() })
async function openReviews(summary: FeedbackSummary): Promise<void> {
  sourceSummary.value = summary
  sourceVisible.value = true
  await sourceState.execute(feedbackParams(summary.scopeType as 'STOCK' | 'INDUSTRY', summary.scopeId))
}
async function retrySource(): Promise<void> {
  if (sourceSummary.value) await sourceState.execute(feedbackParams(sourceSummary.value.scopeType as 'STOCK' | 'INDUSTRY', sourceSummary.value.scopeId))
}
onMounted(async () => {
  await accountStore.load()
  if (!accountStore.accounts.some((account) => account.accountId === accountId.value)) accountId.value = accountStore.selectedAccountId || accountStore.accounts[0]?.accountId || ''
  await load()
})
</script>

<template>
  <section data-testid="trading-feedback-workspace">
    <FactorValidationAlert :evidence="factorState.data.value ?? []" :loading="factorState.loading.value && !factorState.data.value" :error="factorState.error.value" @retry="factorState.execute()" />
    <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load">
      <el-form-item label="交易账户"><el-select v-model="accountId" filterable style="width: 250px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="`${account.name}（${account.accountId}）`" :value="account.accountId" /></el-select></el-form-item>
      <el-form-item label="评价起点"><el-date-picker v-model="fromDate" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item>
      <el-form-item label="反馈 / 评价 asOf"><el-date-picker v-model="asOfDate" value-format="YYYY-MM-DD" style="width: 165px" /></el-form-item>
      <el-form-item><el-button native-type="submit" type="primary" :disabled="!accountId || !fromDate || !asOfDate || !!rangeError">查询</el-button></el-form-item>
    </el-form></el-card>
    <el-alert v-if="rangeError" :title="rangeError" type="warning" :closable="false" class="page-notice" data-testid="feedback-range-error" />

    <el-tabs v-model="activeTab" class="feedback-tabs">
      <el-tab-pane label="反馈指标" name="feedback">
        <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load"><el-form-item label="股票代码"><el-input v-model="stockCode" placeholder="例如 600285" style="width: 180px" /></el-form-item><el-form-item><el-button native-type="submit">查询该股票</el-button><el-button @click="stockCode = '002948'; load()">青岛银行</el-button><el-button @click="stockCode = '600285'; load()">羚锐制药</el-button></el-form-item></el-form></el-card>
        <FeedbackSummaryCard v-if="stockState.data.value" :summary="stockState.data.value" :title="`${stockCode} · 股票反馈（20D）`" :loading="stockState.loading.value && !stockState.data.value" :error="stockState.error.value" @reviews="openReviews" @retry="load" />
        <DataState v-else :loading="stockState.loading.value" :error="stockState.error.value" :empty="false" @retry="load" />
        <div class="feedback-industry-grid">
          <FeedbackSummaryCard v-if="medState.data.value" :summary="medState.data.value" title="医药行业反馈（20D）" :loading="medState.loading.value && !medState.data.value" :error="medState.error.value" @reviews="openReviews" @retry="load" />
          <DataState v-else :loading="medState.loading.value" :error="medState.error.value" :empty="false" @retry="load" />
          <FeedbackSummaryCard v-if="bankState.data.value" :summary="bankState.data.value" title="银行行业反馈（20D）" :loading="bankState.loading.value && !bankState.data.value" :error="bankState.error.value" @reviews="openReviews" @retry="load" />
          <DataState v-else :loading="bankState.loading.value" :error="bankState.error.value" :empty="false" @retry="load" />
        </div>
      </el-tab-pane>
      <el-tab-pane label="组合评价 v2" name="evaluation"><PortfolioEvaluationPanel v-if="activeTab === 'evaluation'" :data="evaluationState.data.value" :loading="evaluationState.loading.value && !evaluationState.data.value" :error="evaluationState.error.value" @retry="load" /></el-tab-pane>
      <el-tab-pane label="Brinson 归因" name="brinson"><BrinsonAttributionPanel v-if="activeTab === 'brinson'" :data="brinsonState.data.value" :loading="brinsonState.loading.value && !brinsonState.data.value" :error="brinsonState.error.value" @retry="load" /></el-tab-pane>
      <el-tab-pane label="TCA 执行质量" name="tca"><TcaSummaryPanel v-if="activeTab === 'tca'" :data="tcaState.data.value" :loading="tcaState.loading.value && !tcaState.data.value" :error="tcaState.error.value" @retry="load" /></el-tab-pane>
      <el-tab-pane label="反馈闸门 Shadow" name="gate"><FeedbackGatePanel v-if="activeTab === 'gate'" :account-id="accountId" :outcome-as-of="asOfDate" :rules="props.rules" /></el-tab-pane>
    </el-tabs>

    <FeedbackSourceDrawer v-model="sourceVisible" :summary="sourceSummary" :reviews="sourceReviews" :loading="sourceState.loading.value" :error="sourceState.error.value" @retry="retrySource" />
  </section>
</template>

<style scoped>
.feedback-tabs { margin-top: 18px; }
.feedback-industry-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
@media (max-width: 1100px) { .feedback-industry-grid { grid-template-columns: 1fr; } }
</style>
