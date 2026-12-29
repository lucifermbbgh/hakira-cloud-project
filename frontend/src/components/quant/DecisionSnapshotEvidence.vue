<script setup lang="ts">
import Decimal from 'decimal.js'
import { computed, ref, watch } from 'vue'

import type { Decision360, Decision360Candidate, Decision360FactorItem, QuantMetric, QuantMetricObservation, QuantRuleItem } from '@/api/quant'
import DecisionCandidateEvaluation from '@/components/quant/DecisionCandidateEvaluation.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatAmount, sumAmounts } from '@/utils/formatAmount'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'
import { metricNumber } from '@/utils/quantResearch'

const props = defineProps<{ data: Decision360 }>()
const activeSection = ref('rule')
const selectedFactorCode = ref('')
const candidateFilter = ref<'issues' | 'orderable' | 'selected' | 'unselected' | 'all'>('selected')
const candidateDialogVisible = ref(false)
const selectedCandidate = ref<Decision360Candidate>()
const metricDialogVisible = ref(false)
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
const snapshot = computed(() => props.data.decisionDoc.snapshot)
const rule = computed(() => snapshot.value?.rule)
const factors = computed(() => snapshot.value?.factorTrace ?? [])
const candidates = computed(() => snapshot.value?.candidates ?? [])
const calculations = computed(() => snapshot.value?.calculation ?? [])
const constraints = computed(() => snapshot.value?.constraints ?? {})
const selectedFactor = computed(() => factors.value.find((item) => item.code === selectedFactorCode.value) ?? factors.value[0])
const selectedCandidateEvaluations = computed(() => (props.data.ruleEvaluations ?? []).filter((item) => item.candidateCode === selectedCandidate.value?.code))
const selectedCandidateFactor = computed(() => factors.value.find((item) => item.code === selectedCandidate.value?.code))
const selectedCandidateCalculation = computed(() => selectedCandidate.value ? calculationFor(selectedCandidate.value.code) : undefined)
const selectedCandidates = computed(() => candidates.value.filter((item) => item.selected))
const blockedCandidates = computed(() => selectedCandidates.value.filter((item) => !item.orderable))
const orderableCount = computed(() => selectedCandidates.value.filter((item) => item.orderable).length)
const candidateRows = computed(() => candidates.value.filter((item) => {
  if (candidateFilter.value === 'issues') return item.selected && !item.orderable
  if (candidateFilter.value === 'orderable') return item.selected && item.orderable
  if (candidateFilter.value === 'selected') return item.selected
  if (candidateFilter.value === 'unselected') return !item.selected
  return true
}))
const totalBudget = computed(() => {
  const value = props.data.decision?.totalBudget ?? constraints.value.totalBudget
  return typeof value === 'number' ? value : undefined
})
const estimatedAmount = computed(() => {
  const items = props.data.items ?? []
  return items.length ? sumAmounts(items.map((item) => item.estimatedAmount)) : calculations.value.length ? sumAmounts(calculations.value.map((item) => item.estimatedAmount)) : null
})
const remainingBudget = computed(() => totalBudget.value === undefined || estimatedAmount.value === null ? null : new Decimal(totalBudget.value).minus(estimatedAmount.value).toFixed(2))
const constraintLabels: Record<string, string> = {
  totalBudget: '总预算', maxItems: '最大标的数', targetWeight: '单标的权重', targetWeightFormula: '权重公式',
  budgetUseRatio: '预算使用比例', perItemWeightCap: '单标的权重上限', lotSize: '整手数量',
  referencePriceBasis: '参考价口径', executionPolicy: '执行口径', tif: '有效期限', formalOrderType: '正式订单类型',
}
const constraintRows = computed(() => Object.entries(constraints.value).filter(([key]) => key !== 'exitPolicy').map(([key, value]) => ({
  key, label: constraintLabels[key] ?? key, value: constraintValue(key, value),
})))
const exitPolicyLabels: Record<string, string> = { takeProfitNetPct: '止盈（费后）', stopLossPct: '止损', stopRule: '触发方式', timeExit: '时间退出' }
const exitPolicy = computed(() => {
  const value = constraints.value.exitPolicy ?? props.data.decision?.exitPolicy ?? {}
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? value as Record<string, unknown> : {}
})
const exitRows = computed(() => Object.entries(exitPolicy.value).map(([key, value]) => ({
  key, label: exitPolicyLabels[key] ?? key, value: typeof value === 'number' && key.endsWith('Pct') ? formatPercent(value) : String(value ?? '--'),
})))
const provenanceLabels: Record<string, string> = {
  question: '研究问题', thesis: '论点', assumptions: '假设', evidence: '证据', invalidation: '证伪条件', alternatives: '备选方案',
  risks: '风险', dataCutoff: '数据截止', universe: '股票池', ruleVersion: '规则版本', metrics: '指标定义',
  factorTrace: '因子轨迹', constraints: '约束', calculation: '数量计算', notSelected: '未选原因', exitPolicy: '退出策略',
}
const provenanceRows = computed(() => Object.entries(props.data.decisionDoc.provenance ?? {}).map(([key, value]) => ({ key, label: provenanceLabels[key] ?? key, value })))
function constraintValue(key: string, value: unknown): string {
  if (value === null || value === undefined) return '--'
  if (typeof value === 'number') {
    if (key === 'totalBudget') return formatAmount(value)
    if (['targetWeight', 'budgetUseRatio', 'perItemWeightCap'].includes(key)) return formatPercent(value)
    return metricNumber(value)
  }
  return typeof value === 'object' ? JSON.stringify(value) : String(value)
}
function metricRawValue(metricCode: string, value: number | null | undefined): string {
  const metric = snapshot.value?.metrics?.find((item) => item.metricCode === metricCode)
  if (metric?.unit === 'ratio') return formatPercent(value, 4)
  if (metric?.unit === 'CNY') return formatAmount(value)
  return metricNumber(value, metric?.unit)
}
function metricName(metricCode: string): string {
  return snapshot.value?.metrics?.find((item) => item.metricCode === metricCode)?.metricName ?? '中文指标名未提供'
}
function calculationFor(code: string) {
  return calculations.value.find((item) => item.code === code)
}
function oneLotAmountFor(code: string): string | null {
  const calculation = calculationFor(code)
  if (calculation?.referencePrice === undefined || !calculation.inputs?.lotSize) return null
  return new Decimal(calculation.referencePrice).times(calculation.inputs.lotSize).toFixed(2)
}
function openCandidate(candidate: Decision360Candidate): void {
  selectedCandidate.value = candidate
  candidateDialogVisible.value = true
}
function openFactorMetric(item: Decision360FactorItem): void {
  dialogMetric.value = snapshot.value?.metrics?.find((metric) => metric.metricCode === item.metricCode)
  dialogObservation.value = {
    code: selectedFactor.value?.code, name: selectedFactor.value?.name, tradeDate: snapshot.value?.dataCutoff?.slice(0, 10),
    value: item.rawValue, percentile: item.percentile, direction: item.direction, weight: item.weight,
    operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2, pass: item.pass,
    contributionPoints: item.contributionPoints, contributionShare: item.contributionShare,
    sourceLabel: 'decisionDoc.snapshot.factorTrace',
  }
  metricDialogVisible.value = true
}
function openRuleCondition(item: QuantRuleItem): void {
  dialogMetric.value = snapshot.value?.metrics?.find((metric) => metric.metricCode === item.metricCode)
  dialogObservation.value = { weight: item.weight, operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2, sourceLabel: `${rule.value?.ruleName ?? '决策规则'} · 快照定义；未选择观测标的` }
  metricDialogVisible.value = true
}
function candidateReason(candidate: Decision360Candidate): string {
  if (candidate.orderable) return '可下单'
  const base = candidate.reason || candidate.reasonCode || '未提供原因'
  const calculation = calculationFor(candidate.code)
  if (calculation?.plannedQty === 0 && calculation.targetAmount !== undefined && calculation.referencePrice !== undefined) {
    const lotSize = calculation.inputs?.lotSize ?? (typeof constraints.value.lotSize === 'number' ? constraints.value.lotSize : undefined)
    if (lotSize) {
      const oneLotAmount = new Decimal(calculation.referencePrice).times(lotSize)
      if (oneLotAmount.gt(calculation.targetAmount)) {
        return `一手 ${lotSize} 股金额 ${formatAmount(oneLotAmount.toFixed(2))} 元 > 目标金额 ${formatAmount(calculation.targetAmount)} 元，预算不足，不可下单`
      }
    }
  }
  return base
}
watch(() => props.data.decisionId, () => {
  activeSection.value = 'rule'
  selectedFactorCode.value = factors.value.find((item) => item.selected)?.code ?? factors.value[0]?.code ?? ''
  candidateFilter.value = 'selected'
  selectedCandidate.value = undefined
  candidateDialogVisible.value = false
  metricDialogVisible.value = false
}, { immediate: true })
</script>

<template>
  <section v-if="snapshot" class="decision-snapshot" data-testid="decision-snapshot-evidence">
    <div class="decision-snapshot__summary">
      <div><span>决策预算</span><strong><MoneyText :value="totalBudget" /></strong><small>决策输入，不是实际成交</small></div>
      <div><span>预计成交金额</span><strong><MoneyText :value="estimatedAmount" /></strong><small>未含费用 · 计划 {{ data.precheck.counts?.plannedQty ?? '--' }} 股</small></div>
      <div><span>预算余额</span><strong><MoneyText :value="remainingBudget" /></strong><small>按参考价与整手向下取整</small></div>
      <div><span>候选 / 入选</span><strong>{{ snapshot.universe?.size ?? candidates.length }} / {{ selectedCandidates.length }}</strong><small>{{ rule?.ruleType ?? '--' }} · Top {{ rule?.topN ?? '--' }}</small></div>
      <div><span>入选但约束否决</span><strong :class="{ 'is-warning': blockedCandidates.length }">{{ blockedCandidates.length }}</strong><small>必须逐条复核原因</small></div>
    </div>

    <el-tabs v-model="activeSection" class="decision-snapshot__tabs">
      <el-tab-pane label="决策说明书" name="rule">
        <el-card shadow="never" class="decision-snapshot__card">
          <template #header><div class="decision-snapshot__heading"><strong>规则与数据快照</strong><span>{{ snapshot.schemaVersion ?? '--' }} · {{ snapshot.captureStage ?? '--' }}</span></div></template>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="决策来源">{{ data.decision?.source ?? '--' }} / {{ data.decision?.status ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="规则">{{ rule?.ruleName ?? '中文规则名未提供' }}（{{ rule?.ruleId ?? '--' }}） · v{{ rule?.ruleVersion ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="当前规则版本">{{ rule?.currentVersion ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="规则名称" :span="2">{{ rule?.ruleName ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="定义完整">{{ rule?.definitionComplete === undefined ? '未提供' : rule.definitionComplete ? '是' : '否' }}</el-descriptions-item>
            <el-descriptions-item label="数据截止">{{ formatDateTime(snapshot.dataCutoff) }}</el-descriptions-item>
            <el-descriptions-item label="快照创建">{{ formatDateTime(snapshot.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="冻结时间">{{ snapshot.frozenAt ? formatDateTime(snapshot.frozenAt) : '未冻结' }}</el-descriptions-item>
            <el-descriptions-item label="股票池">{{ snapshot.universe?.type ?? '--' }} · {{ snapshot.universe?.industryCode ?? '--' }} · {{ snapshot.universe?.size ?? '--' }} 只</el-descriptions-item>
            <el-descriptions-item label="规则运行" :span="2"><router-link v-if="snapshot.universe?.runId" :to="{ name: 'QuantRuns', query: { runId: snapshot.universe.runId, ruleId: rule?.ruleId } }" class="entry-id">{{ snapshot.universe.runId }}</router-link><span v-else>--</span></el-descriptions-item>
            <el-descriptions-item label="规则说明" :span="3">{{ rule?.description || '--' }}</el-descriptions-item>
            <el-descriptions-item label="快照校验和" :span="3"><code class="decision-snapshot__hash">{{ snapshot.contentHash || '--' }}</code></el-descriptions-item>
          </el-descriptions>
          <el-table :data="rule?.items ?? []" border stripe class="reconcile-panel">
            <el-table-column prop="seq" label="#" width="60" align="right" />
            <el-table-column label="指标（中文名 / 代码）" min-width="200"><template #default="{ row }"><el-button link type="primary" @click="openRuleCondition(row)">{{ metricName(row.metricCode) }}（{{ row.metricCode }}）</el-button></template></el-table-column>
            <el-table-column label="权重 / 条件" min-width="180"><template #default="{ row }"><el-button link type="primary" @click="openRuleCondition(row)">{{ row.weight ?? `${row.operator ?? '--'} ${row.threshold1 ?? ''}${row.threshold2 == null ? '' : ' ~ ' + row.threshold2}` }}</el-button></template></el-table-column>
          </el-table>
          <el-alert :title="snapshot.captureStage === 'BACKFILL' ? '这是历史回补快照，不是正式前瞻样本；规则输入可复核，但不能消除事后记录偏差。' : '快照来自真实决策输入；仍需按 precheck 判断是否形成正式样本。'" :type="snapshot.captureStage === 'BACKFILL' ? 'warning' : 'info'" :closable="false" class="reconcile-panel" />
        </el-card>
        <div class="decision-snapshot__two-columns">
          <el-card shadow="never" class="decision-snapshot__card">
            <template #header><strong>人工说明与证据来源</strong></template>
            <el-alert v-if="!data.decisionDoc.memo" title="人工决策说明书未记录；规则元数据与计算轨迹不能替代人工假设、风险与证伪条件。" type="warning" :closable="false" />
            <pre v-else class="json-panel">{{ JSON.stringify(data.decisionDoc.memo, null, 2) }}</pre>
            <el-table :data="provenanceRows" border size="small" class="reconcile-panel">
              <el-table-column prop="label" label="内容" min-width="120" />
              <el-table-column prop="value" label="来源标记" min-width="170" />
            </el-table>
          </el-card>
          <el-card shadow="never" class="decision-snapshot__card">
            <template #header><strong>冻结的退出策略</strong></template>
            <el-descriptions :column="1" border size="small"><el-descriptions-item v-for="row in exitRows" :key="row.key" :label="row.label">{{ row.value }}</el-descriptions-item></el-descriptions>
            <el-empty v-if="!exitRows.length" description="未提供退出策略" />
            <p class="text-muted">这里展示决策输入参数；不代表已有逐笔退出触发或成交证据。</p>
          </el-card>
        </div>
      </el-tab-pane>

      <el-tab-pane :label="`指标与评分证据（${factors.length}）`" name="factors">
        <el-card shadow="never" class="decision-snapshot__card">
          <template #header><div class="decision-snapshot__heading"><strong>逐股因子轨迹</strong><el-select v-model="selectedFactorCode" filterable data-testid="factor-stock-select" style="width: 240px"><el-option v-for="item in factors" :key="item.code" :label="`${item.rankNo ?? '--'} · ${item.code} ${item.name ?? ''}`" :value="item.code" /></el-select></div></template>
          <template v-if="selectedFactor">
            <div class="coverage-toolbar"><div><strong>{{ selectedFactor.code }} {{ selectedFactor.name }}</strong><span class="text-muted"> · 综合分 {{ selectedFactor.score?.toFixed(2) ?? '--' }} · 第 {{ selectedFactor.rankNo ?? '--' }} 名</span></div><div><el-tag :type="selectedFactor.selected ? 'success' : 'info'">{{ selectedFactor.selected ? '已入选' : '未入选' }}</el-tag><StatusTag v-if="selectedFactor.traceStatus" :status="selectedFactor.traceStatus" /></div></div>
            <el-table :data="selectedFactor.items ?? []" border stripe>
              <el-table-column label="指标（点击复核）" min-width="190"><template #default="{ row }"><el-button link type="primary" @click="openFactorMetric(row)">{{ metricName(row.metricCode) }}（{{ row.metricCode }}）</el-button></template></el-table-column>
              <el-table-column label="原始值（点击复核）" min-width="145" align="right"><template #default="{ row }"><el-button link type="primary" @click="openFactorMetric(row)">{{ metricRawValue(row.metricCode, row.rawValue) }}</el-button></template></el-table-column>
              <el-table-column label="横截面百分位" min-width="135" align="right"><template #default="{ row }">{{ formatPercent(row.percentile) }}</template></el-table-column>
              <el-table-column prop="direction" label="方向" width="100" />
              <el-table-column label="权重（点击复核）" width="120" align="right"><template #default="{ row }"><el-button link type="primary" @click="openFactorMetric(row)">{{ row.weight ?? '--' }}</el-button></template></el-table-column>
              <el-table-column label="评分贡献分" width="115" align="right"><template #default="{ row }">{{ row.contributionPoints?.toFixed(4) ?? '--' }}</template></el-table-column>
              <el-table-column label="评分贡献占比" min-width="180"><template #default="{ row }"><el-progress v-if="row.contributionShare !== null && row.contributionShare !== undefined" :percentage="Math.min(100, Math.max(0, row.contributionShare * 100))" :format="(value: number) => `${value.toFixed(2)}%`" /><span v-else>--</span></template></el-table-column>
              <el-table-column label="条件通过" width="100"><template #default="{ row }">{{ row.pass === null || row.pass === undefined ? '不适用 / 未提供' : row.pass ? '是' : '否' }}</template></el-table-column>
            </el-table>
            <p class="text-muted">贡献分与贡献占比只解释 SCORE 评分，不是收益或盈亏贡献。{{ snapshot.roundingNote || '' }}</p>
          </template>
          <el-empty v-else description="该快照没有因子轨迹" />
        </el-card>
      </el-tab-pane>

      <el-tab-pane :label="`候选与排除原因（${candidates.length}）`" name="candidates">
        <el-card shadow="never" class="decision-snapshot__card" data-testid="decision-candidate-evidence">
          <template #header><div class="decision-snapshot__heading"><strong>入选不等于可下单</strong><el-radio-group v-model="candidateFilter" size="small"><el-radio-button value="issues">约束否决 {{ blockedCandidates.length }}</el-radio-button><el-radio-button value="orderable">可下单 {{ orderableCount }}</el-radio-button><el-radio-button value="selected">入选 TopN {{ selectedCandidates.length }}</el-radio-button><el-radio-button value="unselected">未入选 {{ candidates.length - selectedCandidates.length }}</el-radio-button><el-radio-button value="all">全部 {{ candidates.length }}</el-radio-button></el-radio-group></div></template>
          <el-alert v-if="blockedCandidates.length" :title="`${orderableCount} 只入选标的可下单，${blockedCandidates.length} 只入选标的计划数量为 0 或不可下单；原因来自 candidates 与 calculation。`" type="warning" :closable="false" class="page-notice" />
          <el-table :data="candidateRows" border stripe max-height="520" :row-class-name="({ row }: { row: Decision360Candidate }) => row.selected && !row.orderable ? 'decision-snapshot__blocked' : ''">
            <el-table-column prop="rankNo" label="排名" width="70" align="right" />
            <el-table-column prop="code" label="代码" width="100" />
            <el-table-column prop="name" label="名称" min-width="115" />
            <el-table-column label="综合分" width="90" align="right"><template #default="{ row }">{{ row.score?.toFixed(2) ?? '--' }}</template></el-table-column>
            <el-table-column label="入选 / 可下单" width="125"><template #default="{ row }"><el-tag :type="row.selected ? 'success' : 'info'" size="small">{{ row.selected ? '入选' : '未入选' }}</el-tag> / {{ row.orderable ? '可下单' : '不可下单' }}</template></el-table-column>
            <el-table-column label="目标金额" width="115" align="right"><template #default="{ row }"><MoneyText :value="calculationFor(row.code)?.targetAmount" /></template></el-table-column>
            <el-table-column label="一手金额" width="115" align="right"><template #default="{ row }"><MoneyText :value="oneLotAmountFor(row.code)" /></template></el-table-column>
            <el-table-column label="计划数量" width="100" align="right"><template #default="{ row }">{{ calculationFor(row.code)?.plannedQty ?? '--' }}</template></el-table-column>
            <el-table-column label="预估金额" width="115" align="right"><template #default="{ row }"><MoneyText :value="calculationFor(row.code)?.estimatedAmount" /></template></el-table-column>
            <el-table-column label="真实原因" min-width="310"><template #default="{ row }">{{ candidateReason(row) }}</template></el-table-column>
            <el-table-column label="规则与约束评价" width="145"><template #default="{ row }"><el-button link type="primary" :data-testid="`candidate-evaluation-${row.code}`" @click="openCandidate(row)">查看评价明细</el-button></template></el-table-column>
          </el-table>
        </el-card>
      </el-tab-pane>

      <el-tab-pane :label="`数量计算与约束（${calculations.length}）`" name="calculation">
        <el-card shadow="never" class="decision-snapshot__card">
          <template #header><strong>冻结约束</strong></template>
          <el-descriptions :column="3" border size="small"><el-descriptions-item v-for="row in constraintRows" :key="row.key" :label="row.label">{{ row.value }}</el-descriptions-item></el-descriptions>
        </el-card>
        <el-card shadow="never" class="decision-snapshot__card">
          <template #header><div class="decision-snapshot__heading"><strong>逐股数量计算</strong><span>{{ calculations[0]?.formula || '--' }}</span></div></template>
          <el-table :data="calculations" border stripe max-height="520">
            <el-table-column prop="code" label="代码" width="100" />
            <el-table-column label="目标权重" width="100" align="right"><template #default="{ row }">{{ formatPercent(row.targetWeight) }}</template></el-table-column>
            <el-table-column label="目标金额" min-width="115" align="right"><template #default="{ row }"><MoneyText :value="row.targetAmount" /></template></el-table-column>
            <el-table-column label="参考价" width="100" align="right"><template #default="{ row }"><MoneyText :value="row.referencePrice" /></template></el-table-column>
            <el-table-column label="整手" width="75" align="right"><template #default="{ row }">{{ row.inputs?.lotSize ?? '--' }}</template></el-table-column>
            <el-table-column prop="plannedQty" label="计划数量" width="100" align="right" />
            <el-table-column label="预估金额" min-width="115" align="right"><template #default="{ row }"><MoneyText :value="row.estimatedAmount" /></template></el-table-column>
            <el-table-column prop="rounding" label="舍入口径" min-width="230" />
          </el-table>
        </el-card>
      </el-tab-pane>

      <el-tab-pane :label="`血缘与未知项（${snapshot.unknowns?.length ?? 0}）`" name="lineage">
        <div class="decision-snapshot__two-columns">
          <el-card shadow="never" class="decision-snapshot__card">
            <template #header><strong>未知项与不可推断内容</strong></template>
            <el-table :data="snapshot.unknowns ?? []" border stripe><el-table-column prop="field" label="字段" min-width="150" /><el-table-column prop="reason" label="原因" min-width="220" /><el-table-column prop="detail" label="说明" min-width="250" /></el-table>
            <el-empty v-if="!snapshot.unknowns?.length" description="没有记录的未知项" />
          </el-card>
          <el-card shadow="never" class="decision-snapshot__card">
            <template #header><strong>来源引用与审核记录</strong></template>
            <h5>来源引用</h5><pre class="json-panel">{{ JSON.stringify(snapshot.sourceRefs ?? [], null, 2) }}</pre>
            <h5>复盘审核</h5><pre class="json-panel">{{ JSON.stringify(data.reviewAudits ?? [], null, 2) }}</pre>
            <p class="text-muted">空数组表示当前接口没有来源引用或复盘审核记录，不以文字推断补齐。</p>
          </el-card>
        </div>
      </el-tab-pane>
    </el-tabs>
    <el-drawer v-model="candidateDialogVisible" size="88%" direction="rtl" destroy-on-close append-to-body :title="`${selectedCandidate?.code ?? ''} ${selectedCandidate?.name ?? ''} · 规则与约束评价`">
      <DecisionCandidateEvaluation v-if="selectedCandidate" :candidate="selectedCandidate" :factor="selectedCandidateFactor" :calculation="selectedCandidateCalculation" :rule="rule" :constraints="constraints" :metrics="snapshot.metrics ?? []" :evaluations="selectedCandidateEvaluations" />
    </el-drawer>
    <QuantMetricEvidenceDialog v-model="metricDialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
  <el-alert v-else title="该决策没有冻结输入快照，无法还原当时的规则、因子贡献和候选排除原因。" type="info" :closable="false" class="reconcile-panel" />
</template>

<style scoped>
.decision-snapshot { margin-top: 18px; }
.decision-snapshot__summary { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; }
.decision-snapshot__summary > div { display: flex; flex-direction: column; gap: 5px; padding: 14px; border: 1px solid #dce5f0; border-radius: 8px; background: #fff; }
.decision-snapshot__summary span, .decision-snapshot__summary small { color: #7a8798; font-size: 12px; }
.decision-snapshot__summary strong { color: #1f2d3d; font-size: 21px; }
.decision-snapshot__summary .is-warning { color: #b25b16; }
.decision-snapshot__tabs { margin-top: 16px; }
.decision-snapshot__card { margin-bottom: 14px; border-color: #dce5f0; }
.decision-snapshot__heading { display: flex; align-items: center; justify-content: space-between; gap: 14px; }
.decision-snapshot__heading > span { color: #7a8798; font-size: 12px; font-weight: 400; }
.decision-snapshot__two-columns { display: grid; grid-template-columns: minmax(0, 1.2fr) minmax(320px, .8fr); gap: 14px; align-items: start; }
.decision-snapshot__hash { word-break: break-all; }
.decision-snapshot__blocked { --el-table-tr-bg-color: #fff8ed; }
h5 { margin: 0 0 8px; font-size: 13px; }
h5:not(:first-child) { margin-top: 14px; }
@media (max-width: 1200px) { .decision-snapshot__summary { grid-template-columns: repeat(3, minmax(0, 1fr)); } .decision-snapshot__two-columns { grid-template-columns: 1fr; } }
@media (max-width: 760px) { .decision-snapshot__summary { grid-template-columns: 1fr; } }
</style>
