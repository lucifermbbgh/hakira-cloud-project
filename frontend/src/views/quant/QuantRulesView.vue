<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import type { QuantIndustry, QuantMetric, QuantMetricObservation, QuantRule, QuantRuleItem, QuantRunDetail } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import QuantRuleEditor from '@/components/quant/QuantRuleEditor.vue'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{
  rules: QuantRule[]
  metrics: QuantMetric[]
  industries: QuantIndustry[]
  selectedRuleId: string
  canManage: boolean
}>()
const emit = defineEmits<{ select: [string]; saved: [string]; run: [QuantRunDetail] }>()
const selectedType = ref('ALL')
const selectedIndustries = ref<string[]>([])
const ruleKeyword = ref('')
const metricDialogVisible = ref(false)
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
const filteredRules = computed(() => props.rules.filter((rule) => {
  if (selectedType.value !== 'ALL' && rule.ruleType !== selectedType.value) return false
  if (selectedIndustries.value.length && !selectedIndustries.value.includes(rule.industryCode)) return false
  const query = ruleKeyword.value.trim().toLowerCase()
  return !query || [rule.ruleName, rule.ruleId, rule.description].some((value) => value.toLowerCase().includes(query))
}))
const selectedRule = computed(() => props.rules.find((rule) => rule.ruleId === props.selectedRuleId))
function typeCount(type: string): number { return props.rules.filter((rule) => rule.ruleType === type).length }
function choose(ruleId: string): void { emit('select', ruleId) }
function industryName(code: string): string { return props.industries.find((item) => item.industryCode === code)?.industryName ?? '中文行业名未提供' }
function metricName(code: string): string { return props.metrics.find((item) => item.metricCode === code)?.metricName ?? '中文指标名未提供' }
function actionText(rule: QuantRule): string {
  if (rule.ruleType === 'SCORE') return `同日横截面百分位加权评分，按综合分取 Top ${rule.topN ?? '--'}。`
  if (rule.ruleType === 'TRIGGER') return `逐项判断阈值条件，以 ${rule.logicOp} 组合命中结果。`
  return '当前接口未提供该类型的动作定义。'
}
function openCondition(item: QuantRuleItem): void {
  if (!selectedRule.value) return
  dialogMetric.value = props.metrics.find((metric) => metric.metricCode === item.metricCode)
  dialogObservation.value = {
    weight: item.weight, operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2,
    sourceLabel: `${selectedRule.value.ruleName} · 规则定义；未选择观测标的`,
  }
  metricDialogVisible.value = true
}
watch(filteredRules, (rules) => {
  if (!rules.some((rule) => rule.ruleId === props.selectedRuleId)) choose(rules[0]?.ruleId ?? '')
}, { immediate: true })
</script>

<template>
  <section data-testid="quant-rules-page">
    <el-alert title="规则库只负责定义、条件、动作、退出和版本。命中审查与任务看板已拆为独立页面；浏览定义不会触发手工运行。" type="info" :closable="false" class="page-notice" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent>
        <el-form-item label="搜索规则"><el-input v-model="ruleKeyword" clearable placeholder="中文名称、规则 ID 或描述" style="width: 280px" /></el-form-item>
        <el-form-item label="行业（多选）"><el-select v-model="selectedIndustries" multiple filterable collapse-tags style="width: 260px"><el-option v-for="industry in props.industries" :key="industry.industryCode" :label="industry.industryName" :value="industry.industryCode" /></el-select></el-form-item>
        <el-form-item><el-radio-group v-model="selectedType" data-testid="rule-type-filter"><el-radio-button value="ALL">全部 {{ props.rules.length }}</el-radio-button><el-radio-button value="SCORE">SCORE {{ typeCount('SCORE') }}</el-radio-button><el-radio-button value="TRIGGER">TRIGGER {{ typeCount('TRIGGER') }}</el-radio-button><el-radio-button value="EXIT">EXIT {{ typeCount('EXIT') }}</el-radio-button></el-radio-group></el-form-item>
      </el-form>
    </el-card>
    <DataState :empty="filteredRules.length === 0" :empty-text="selectedType === 'EXIT' ? '当前没有独立 EXIT 规则实体；决策快照中的退出策略不等同于 EXIT 规则。' : '没有符合搜索与筛选条件的规则'">
      <div class="quant-rule-library">
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">规则目录 <small>{{ filteredRules.length }} 条</small></div></template>
          <el-table :data="filteredRules" border stripe highlight-current-row row-key="ruleId" @row-click="(row: QuantRule) => choose(row.ruleId)">
            <el-table-column label="规则（中文名 / ID）" min-width="240"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.ruleName }}</strong><span class="entry-id">{{ row.ruleId }}</span></div></template></el-table-column>
            <el-table-column prop="ruleType" label="类型" width="95" />
            <el-table-column prop="version" label="版本" width="70" align="right" />
            <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          </el-table>
        </el-card>
        <el-card v-if="selectedRule" class="panel-card" shadow="never">
          <template #header><div class="panel-title">{{ selectedRule.ruleName }} <small>{{ selectedRule.ruleId }} · v{{ selectedRule.version }}</small></div></template>
          <div class="rule-detail-actions"><router-link :to="{ name: 'QuantRuleHits', query: { ruleId: selectedRule.ruleId } }"><el-button>命中审查</el-button></router-link><router-link :to="{ name: 'QuantRuns', query: { ruleId: selectedRule.ruleId } }"><el-button>任务看板</el-button></router-link></div>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="类型">{{ selectedRule.ruleType }}</el-descriptions-item>
            <el-descriptions-item label="行业">{{ industryName(selectedRule.industryCode) }}（{{ selectedRule.industryCode }}）</el-descriptions-item>
            <el-descriptions-item label="逻辑 / TopN">{{ selectedRule.ruleType === 'TRIGGER' ? selectedRule.logicOp : selectedRule.topN ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="说明" :span="3">{{ selectedRule.description || '--' }}</el-descriptions-item>
            <el-descriptions-item label="动作" :span="3">{{ actionText(selectedRule) }}</el-descriptions-item>
            <el-descriptions-item label="退出定义" :span="3">当前规则实体未提供退出定义；Decision 360 中冻结的退出参数不冒充该字段。</el-descriptions-item>
            <el-descriptions-item label="创建">{{ selectedRule.createdBy || '--' }} · {{ formatDateTime(selectedRule.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="更新">{{ formatDateTime(selectedRule.updatedAt) }}</el-descriptions-item>
            <el-descriptions-item label="当前版本">v{{ selectedRule.version }} · <StatusTag :status="selectedRule.status" /></el-descriptions-item>
          </el-descriptions>
          <div class="coverage-toolbar reconcile-panel"><strong>条件与参数（点击指标、权重或阈值复核）</strong><span class="text-muted">定义与当前观测分开</span></div>
          <el-table :data="selectedRule.items" border stripe>
            <el-table-column prop="seq" label="#" width="60" align="right" />
            <el-table-column label="指标（中文名 / 代码）" min-width="200"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ metricName(row.metricCode) }}（{{ row.metricCode }}）</el-button></template></el-table-column>
            <el-table-column v-if="selectedRule.ruleType === 'SCORE'" label="权重" width="110" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.weight ?? '--' }}</el-button></template></el-table-column>
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" prop="operator" label="运算符" width="100" />
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" label="阈值 1" width="120" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.threshold1 ?? '--' }}</el-button></template></el-table-column>
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" label="阈值 2" width="120" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.threshold2 ?? '--' }}</el-button></template></el-table-column>
          </el-table>
        </el-card>
      </div>
      <el-collapse v-if="selectedRule" class="reconcile-panel">
        <el-collapse-item title="规则维护（创建、升级版本与手动运行）" name="editor">
          <QuantRuleEditor :rules="props.rules" :metrics="props.metrics" :industries="props.industries" :selected-rule-id="props.selectedRuleId" :can-manage="props.canManage" @select="choose" @saved="emit('saved', $event)" @run="emit('run', $event)" />
        </el-collapse-item>
      </el-collapse>
    </DataState>
    <QuantMetricEvidenceDialog v-model="metricDialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
</template>

<style scoped>
.quant-rule-library { display: grid; grid-template-columns: minmax(400px, .8fr) minmax(560px, 1.2fr); gap: 18px; align-items: start; }
.rule-detail-actions { display: flex; justify-content: flex-end; gap: 10px; margin-bottom: 14px; }
.rule-detail-actions a + a { margin-left: 10px; }
@media (max-width: 1200px) { .quant-rule-library { grid-template-columns: 1fr; } }
</style>
