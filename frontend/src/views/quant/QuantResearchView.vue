<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getQuantIndustries, getQuantMetrics, getQuantRules } from '@/api/quant'
import type { QuantRunDetail } from '@/api/quant'
import { getCurrentIdentity } from '@/api/system'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import QuantCatalog from '@/components/quant/QuantCatalog.vue'
import DecisionArchiveView from '@/components/quant/DecisionArchiveView.vue'
import QuantRunDashboard from '@/components/quant/QuantRunDashboard.vue'
import QuantMetricsView from '@/views/quant/QuantMetricsView.vue'
import QuantMetricDetailView from '@/views/quant/QuantMetricDetailView.vue'
import QuantRuleHitsView from '@/views/quant/QuantRuleHitsView.vue'
import QuantRuleDetailView from '@/views/quant/QuantRuleDetailView.vue'
import QuantRulesView from '@/views/quant/QuantRulesView.vue'
import TradingFeedbackView from '@/views/quant/TradingFeedbackView.vue'
import { useRequest } from '@/composables/useRequest'

const route = useRoute()
const router = useRouter()
const activeTab = computed(() => String(route.meta.quantTab ?? 'catalog'))
const descriptions: Record<string, string> = {
  catalog: '按真实行业样本树筛选标的，查看单股指标值；历史成分 as-of 待数据契约补充',
  metrics: '搜索并选择真实指标，进入独立详情复核定义、参数与观测证据',
  metricDetail: '独立指标详情：定义、参数草稿、实际观测、时间序列与计算质量',
  rules: '组合筛选规则目录，点击进入独立规则详情',
  ruleDetail: '独立规则详情：定义、条件、动作、退出和版本，关联命中与任务',
  hits: '按规则、行业、日期、命中和条件判定筛选真实候选，逐条复核指标证据',
  runs: '审查手工规则任务、批次、状态与输出摘要，耗时和质量缺口如实展示',
  feedback: '交易反馈与评价：探索性反馈指标、组合风险、归因、执行质量与 shadow 证据',
  decisions: '查看决策、买前报告、T+1 预览与逐股复盘',
}
const description = computed(() => descriptions[activeTab.value] ?? '量化研究工作台')
const selectedRuleId = ref('')
const selectedRunId = ref('')
const runKey = ref(0)
const canManage = ref(false)
watch(() => [route.query.ruleId, route.query.runId], ([ruleId, runId]) => {
  if (typeof ruleId === 'string') selectedRuleId.value = ruleId
  selectedRunId.value = typeof runId === 'string' ? runId : ''
}, { immediate: true })
const requestState = useRequest(async () => {
  const [rules, metrics, industries] = await Promise.all([getQuantRules(), getQuantMetrics(), getQuantIndustries()])
  return { rules, metrics, industries }
})
const data = computed(() => requestState.data.value)
async function loadRules(): Promise<void> {
  const result = await requestState.execute()
  if (result && !result.rules.some((rule) => rule.ruleId === selectedRuleId.value)) {
    selectedRuleId.value = result.rules.find((rule) => rule.ruleId === 'QR-MED-SCORE-V1')?.ruleId ?? result.rules[0]?.ruleId ?? ''
  }
}
function handleSaved(ruleId: string): void { if (ruleId) selectedRuleId.value = ruleId; void loadRules() }
function handleRun(detail: QuantRunDetail): void {
  selectedRuleId.value = detail.run.ruleId
  selectedRunId.value = detail.run.runId
  runKey.value += 1
  void router.push({ name: 'QuantRuns', query: { runId: detail.run.runId } })
}
onMounted(async () => {
  await loadRules()
  try { canManage.value = (await getCurrentIdentity()).permissions.includes('QUANT_MANAGE') } catch { canManage.value = false }
})
</script>

<template>
  <section>
    <PageHeader title="量化研究工作台" :description="description" />
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value" @retry="loadRules">
      <template v-if="data">
        <QuantCatalog v-if="activeTab === 'catalog'" :industries="data.industries" :metrics="data.metrics" />
        <QuantMetricsView v-else-if="activeTab === 'metrics'" :metrics="data.metrics" />
        <QuantMetricDetailView v-else-if="activeTab === 'metricDetail'" :metrics="data.metrics" :industries="data.industries" :rules="data.rules" />
        <QuantRulesView v-else-if="activeTab === 'rules'" :rules="data.rules" :industries="data.industries" :selected-rule-id="selectedRuleId" @select="selectedRuleId = $event" />
        <QuantRuleDetailView v-else-if="activeTab === 'ruleDetail'" :rules="data.rules" :metrics="data.metrics" :industries="data.industries" :can-manage="canManage" @select="selectedRuleId = $event" @saved="handleSaved" @run="handleRun" />
        <QuantRuleHitsView v-else-if="activeTab === 'hits'" :rules="data.rules" :metrics="data.metrics" :industries="data.industries" />
        <QuantRunDashboard v-else-if="activeTab === 'runs' && selectedRuleId" :rules="data.rules" :rule-id="selectedRuleId" :run-id="selectedRunId" :refresh-key="runKey" :can-manage="canManage" @select-rule="selectedRuleId = $event; selectedRunId = ''" />
        <TradingFeedbackView v-else-if="activeTab === 'feedback'" :rules="data.rules" />
        <DecisionArchiveView v-else-if="activeTab === 'decisions'" :can-manage="canManage" />
      </template>
    </DataState>
  </section>
</template>
