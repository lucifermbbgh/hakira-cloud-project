<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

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

const activeTab = ref('catalog')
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
  activeTab.value = 'runs'
}
onMounted(async () => {
  await loadRules()
  try { canManage.value = (await getCurrentIdentity()).permissions.includes('QUANT_MANAGE') } catch { canManage.value = false }
})
</script>

<template>
  <section>
    <PageHeader title="量化研究工作台" description="从行业与指标目录配置 TRIGGER/SCORE 规则，并复核真实运行排名与逐项指标明细" />
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value" @retry="loadRules">
      <template v-if="data">
        <el-tabs v-model="activeTab" class="quant-tabs">
          <el-tab-pane label="行业与指标目录" name="catalog"><QuantCatalog v-if="activeTab === 'catalog'" /></el-tab-pane>
          <el-tab-pane label="规则编辑器" name="rules"><QuantRuleEditor :rules="data.rules" :metrics="data.metrics" :industries="data.industries" :selected-rule-id="selectedRuleId" :can-manage="canManage" @select="selectedRuleId = $event" @saved="handleSaved" @run="handleRun" /></el-tab-pane>
          <el-tab-pane label="运行结果看板" name="runs"><QuantRunDashboard v-if="selectedRuleId" :rules="data.rules" :rule-id="selectedRuleId" :run-id="selectedRunId" :refresh-key="runKey" @select-rule="selectedRuleId = $event; selectedRunId = ''" /></el-tab-pane>
          <el-tab-pane label="决策与复盘" name="decisions">
            <QuantDecisionReview v-if="activeTab === 'decisions'" :can-manage="canManage" />
          </el-tab-pane>
        </el-tabs>
      </template>
    </DataState>
  </section>
</template>
