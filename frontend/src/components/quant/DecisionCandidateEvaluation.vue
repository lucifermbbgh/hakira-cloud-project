<script setup lang="ts">
import Decimal from 'decimal.js'
import { computed, ref } from 'vue'

import type { Decision360Candidate, Decision360Calculation, Decision360FactorTrace, Decision360SnapshotRule, DecisionRuleEvaluation, QuantMetric, QuantMetricObservation } from '@/api/quant'
import MoneyText from '@/components/common/MoneyText.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import { formatAmount } from '@/utils/formatAmount'
import { formatPercent } from '@/utils/formatPercent'
import { formatQuantMetricValue, metricDirectionLabel } from '@/utils/quantResearch'

interface EvidenceRow extends QuantMetricObservation { metricCode: string; message?: string }
interface EvaluationView {
  key: string
  title: string
  subtitle: string
  outcome: string
  displayOutcome?: string
  summary: string
  rows: EvidenceRow[]
}

const props = defineProps<{
  candidate: Decision360Candidate
  factor?: Decision360FactorTrace
  calculation?: Decision360Calculation
  rule?: Decision360SnapshotRule | null
  constraints: Record<string, unknown>
  metrics: QuantMetric[]
  evaluations?: DecisionRuleEvaluation[]
}>()
const dialogVisible = ref(false)
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
const oneLot = computed(() => {
  const calculation = props.calculation
  if (!calculation?.referencePrice || !calculation.inputs?.lotSize) return null
  return new Decimal(calculation.referencePrice).times(calculation.inputs.lotSize)
})
const budgetEvaluation = computed<EvaluationView>(() => {
  const calculation = props.calculation
  const title = '预算与可下单性约束'
  if (props.candidate.orderable) {
    return { key: 'BUDGET', title, subtitle: 'BUDGET / ORDERABLE', outcome: 'PASS', summary: `通过：计划 ${calculation?.plannedQty ?? '--'} 股，预估金额 ${formatAmount(calculation?.estimatedAmount)} 元；候选 orderable=true。`, rows: [] }
  }
  if (calculation?.plannedQty === 0 && oneLot.value && calculation.targetAmount !== undefined && oneLot.value.gt(calculation.targetAmount)) {
    return { key: 'BUDGET', title, subtitle: 'BUDGET / LOT_SIZE', outcome: 'VETO', summary: `否决：一手 ${calculation.inputs?.lotSize} 股金额 ${formatAmount(oneLot.value.toFixed(2))} 元 > 目标金额 ${formatAmount(calculation.targetAmount)} 元，预算不足，不可下单。`, rows: [] }
  }
  if (props.candidate.orderable === false) {
    return { key: 'BUDGET', title, subtitle: 'BUDGET / ORDERABLE', outcome: 'VETO', summary: `否决：${props.candidate.reason || '候选 orderable=false；未提供更详细计算原因'}`, rows: [] }
  }
  return { key: 'BUDGET', title, subtitle: 'BUDGET / ORDERABLE', outcome: 'INSUFFICIENT', summary: '信息不足：未提供完整的数量计算和可下单性结果。', rows: [] }
})
const scoreEvaluation = computed<EvaluationView>(() => {
  const hasScore = props.candidate.score !== null && props.candidate.score !== undefined
  const outcome = !hasScore || props.candidate.rankNo === undefined ? 'INSUFFICIENT' : props.candidate.triggered ? 'PASS' : 'VETO'
  const comparison = hasScore ? `评分 ${props.candidate.score?.toFixed(2)}/100，排名第 ${props.candidate.rankNo ?? '--'}；` : '未提供完整评分或排名；'
  const result = outcome === 'PASS' ? `进入 Top ${props.rule?.topN ?? '--'}，评分入选；仍需检查下单约束。` : outcome === 'VETO' ? `未进入 Top ${props.rule?.topN ?? '--'}，评分未入选。` : '无法判断评分规则结果。'
  return {
    key: props.rule?.ruleId ?? 'SCORE_UNKNOWN', title: props.rule?.ruleName ?? '评分规则中文名称未提供',
    subtitle: `${props.rule?.ruleId ?? '规则 ID 未提供'} · v${props.rule?.ruleVersion ?? '--'} · SCORE`, outcome,
    summary: `${comparison}${result}`,
    displayOutcome: outcome === 'PASS' ? '入选 TopN' : outcome === 'VETO' ? '未入选' : '信息不足',
    rows: (props.factor?.items ?? []).map((item) => ({ ...item, metricCode: item.metricCode, value: item.rawValue, code: props.candidate.code, name: props.candidate.name, sourceLabel: 'decisionDoc.snapshot.factorTrace' })),
  }
})
const backendEvaluations = computed<EvaluationView[]>(() => (props.evaluations ?? []).map((evaluation, index) => ({
  key: evaluation.evaluationId ?? `${evaluation.ruleId ?? 'EVALUATION'}-${index}`,
  title: evaluation.ruleName ?? '规则中文名称未提供',
  subtitle: `${evaluation.ruleId ?? '规则 ID 未提供'} · v${evaluation.ruleVersion ?? '--'} · ${evaluation.evaluationType ?? evaluation.ruleType ?? '未知类型'}`,
  outcome: evaluation.outcome,
  displayOutcome: evaluation.ruleType === 'SCORE' ? (evaluation.outcome === 'PASS' ? '入选 TopN' : evaluation.outcome === 'VETO' ? '未入选' : '信息不足') : undefined,
  summary: evaluation.reason || evaluation.reasonCode || '未提供评价理由',
  rows: (evaluation.metrics ?? []).map((item) => ({ ...item, code: props.candidate.code, name: props.candidate.name, sourceLabel: evaluation.evidenceRef || 'decision_rule_evaluation' })),
})))
const evaluationViews = computed(() => backendEvaluations.value.length ? backendEvaluations.value : [scoreEvaluation.value, budgetEvaluation.value])
function outcomeLabel(outcome: string): string {
  if (outcome === 'PASS') return '通过'
  if (outcome === 'VETO') return '否决'
  return '信息不足'
}
function outcomeType(outcome: string): 'success' | 'danger' | 'warning' { return outcome === 'PASS' ? 'success' : outcome === 'VETO' ? 'danger' : 'warning' }
function metric(code: string): QuantMetric | undefined { return props.metrics.find((item) => item.metricCode === code) }
function metricLabel(code: string): string { return metric(code)?.metricName ?? '中文指标名未提供' }
function evidenceCondition(row: EvidenceRow): string {
  if (row.operator) return `${row.operator} ${row.threshold1 ?? '--'}${row.threshold2 === null || row.threshold2 === undefined ? '' : ` ～ ${row.threshold2}`}`
  return metricDirectionLabel(row.direction)
}
function openMetric(row: EvidenceRow): void {
  dialogMetric.value = metric(row.metricCode)
  dialogObservation.value = row
  dialogVisible.value = true
}
</script>

<template>
  <section class="candidate-evaluation" data-testid="candidate-rule-evaluation">
    <el-alert v-if="!backendEvaluations.length" title="当前只有一条评分规则与预算/可下单性约束；多规则综合/否决数据尚未提供，以下不解释为多个规则共识。" type="warning" :closable="false" class="page-notice" />
    <el-alert v-else :title="`展示 ${backendEvaluations.length} 条后端规则/约束评价；各自独立呈现，不在前端合并成一个 ruleId。`" type="info" :closable="false" class="page-notice" />
    <el-descriptions :column="4" border size="small" class="candidate-evaluation-summary">
      <el-descriptions-item label="候选">{{ candidate.code }} {{ candidate.name }}</el-descriptions-item>
      <el-descriptions-item label="评分 / 排名">{{ candidate.score?.toFixed(2) ?? '--' }} / 第 {{ candidate.rankNo ?? '--' }} 名</el-descriptions-item>
      <el-descriptions-item label="入选 / 可下单">{{ candidate.selected ? '入选' : '未入选' }} / {{ candidate.orderable ? '可下单' : '不可下单' }}</el-descriptions-item>
      <el-descriptions-item label="计划数量">{{ calculation?.plannedQty ?? '--' }}</el-descriptions-item>
    </el-descriptions>

    <el-card v-for="evaluation in evaluationViews" :key="evaluation.key" shadow="never" class="candidate-evaluation-card" :data-testid="evaluation.key === 'BUDGET' ? 'candidate-budget-evaluation' : undefined">
      <template #header><div class="candidate-evaluation-heading"><div><strong>{{ evaluation.title }}</strong><span>{{ evaluation.subtitle }}</span></div><el-tag :type="outcomeType(evaluation.outcome)">{{ evaluation.displayOutcome ?? outcomeLabel(evaluation.outcome) }}</el-tag></div></template>
      <p class="candidate-evaluation-reason">{{ evaluation.summary }}</p>
      <el-table v-if="evaluation.rows.length" :data="evaluation.rows" border size="small">
        <el-table-column label="指标（中文名 / 代码）" min-width="190"><template #default="{ row }"><el-button link type="primary" @click="openMetric(row)">{{ metricLabel(row.metricCode) }}（{{ row.metricCode }}）</el-button></template></el-table-column>
        <el-table-column label="实际值" min-width="125" align="right"><template #default="{ row }"><el-button link type="primary" @click="openMetric(row)">{{ formatQuantMetricValue(metric(row.metricCode), row.value) }}</el-button></template></el-table-column>
        <el-table-column label="阈值 / 方向" min-width="135"><template #default="{ row }">{{ evidenceCondition(row) }}</template></el-table-column>
        <el-table-column label="百分位" width="105" align="right"><template #default="{ row }">{{ formatPercent(row.percentile) }}</template></el-table-column>
        <el-table-column label="权重" width="80" align="right"><template #default="{ row }"><el-button link type="primary" @click="openMetric(row)">{{ row.weight ?? '--' }}</el-button></template></el-table-column>
        <el-table-column label="贡献 / 判定" min-width="140"><template #default="{ row }">{{ row.contributionPoints?.toFixed(4) ?? (row.pass === true ? '通过' : row.pass === false ? '未通过' : row.message || '非布尔评分项') }}</template></el-table-column>
      </el-table>
      <el-descriptions v-if="evaluation.key === 'BUDGET' && calculation" :column="4" border size="small">
        <el-descriptions-item label="目标金额"><MoneyText :value="calculation.targetAmount" /></el-descriptions-item>
        <el-descriptions-item label="参考价"><MoneyText :value="calculation.referencePrice" /></el-descriptions-item>
        <el-descriptions-item label="一手金额"><MoneyText :value="oneLot?.toFixed(2)" /></el-descriptions-item>
        <el-descriptions-item label="计划数量">{{ calculation.plannedQty ?? '--' }}</el-descriptions-item>
        <el-descriptions-item label="目标权重">{{ formatPercent(calculation.targetWeight) }}</el-descriptions-item>
        <el-descriptions-item label="整手数量">{{ calculation.inputs?.lotSize ?? '--' }}</el-descriptions-item>
        <el-descriptions-item label="执行口径">{{ constraints.executionPolicy ?? '未提供' }} / {{ constraints.tif ?? '未提供' }}</el-descriptions-item>
        <el-descriptions-item label="预估金额"><MoneyText :value="calculation.estimatedAmount" /></el-descriptions-item>
      </el-descriptions>
    </el-card>
    <QuantMetricEvidenceDialog v-model="dialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
</template>

<style scoped>
.candidate-evaluation-summary { margin-bottom: 14px; }
.candidate-evaluation-card { margin-bottom: 14px; }
.candidate-evaluation-heading { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.candidate-evaluation-heading > div { display: flex; flex-direction: column; gap: 4px; }
.candidate-evaluation-heading span { color: #7a8798; font-size: 12px; font-weight: 400; }
.candidate-evaluation-reason { margin: 0 0 14px; color: #27374d; font-size: 14px; font-weight: 600; line-height: 1.7; }
</style>
