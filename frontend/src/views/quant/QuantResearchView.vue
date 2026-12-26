<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getQuantIndustries, getQuantMetrics, getQuantRules } from '@/api/quant'
import type { QuantRunDetail } from '@/api/quant'
import { getCurrentIdentity } from '@/api/system'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import QuantCatalog from '@/components/quant/QuantCatalog.vue'
import QuantDecisionReview from '@/components/quant/QuantDecisionReview.vue'
import QuantRuleEditor from '@/components/quant/QuantRuleEditor.vue'
import QuantRunDashboard from '@/components/quant/QuantRunDashboard.vue'
import { useRequest } from '@/composables/useRequest'

const route = useRoute()
const router = useRouter()
const activeTab = computed(() => String(route.meta.quantTab ?? 'catalog'))
const descriptions: Record<string, string> = {
  catalog: '按行业与指标目录研究真实股票池和逐项指标值',
  rules: '配置 TRIGGER/SCORE 规则与指标条件，并复核版本与参数',
  runs: '复核真实运行排名、净值表现与逐项指标明细',
  decisions: '查看决策、买前报告、T+1 预览与逐股复盘',
}
const description = computed(() => descriptions[activeTab.value] ?? '量化研究工作台')
const selectedRuleId = ref('')
const selectedRunId = ref('')
const runKey = ref(0)
const canManage = ref(false)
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
        <QuantCatalog v-if="activeTab === 'catalog'" />
        <QuantRuleEditor v-else-if="activeTab === 'rules'" :rules="data.rules" :metrics="data.metrics" :industries="data.industries" :selected-rule-id="selectedRuleId" :can-manage="canManage" @select="selectedRuleId = $event" @saved="handleSaved" @run="handleRun" />
        <QuantRunDashboard v-else-if="activeTab === 'runs' && selectedRuleId" :rules="data.rules" :rule-id="selectedRuleId" :run-id="selectedRunId" :refresh-key="runKey" @select-rule="selectedRuleId = $event; selectedRunId = ''" />
        <QuantDecisionReview v-else-if="activeTab === 'decisions'" :can-manage="canManage" />
      </template>
    </DataState>
  </section>
</template>
