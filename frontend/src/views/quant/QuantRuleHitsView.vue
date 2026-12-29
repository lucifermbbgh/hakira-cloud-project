<script setup lang="ts">
import type { TableInstance } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { getQuantRuleRuns, getQuantRun } from '@/api/quant'
import type { QuantIndustry, QuantMetric, QuantMetricObservation, QuantResult, QuantResultItem, QuantRule, QuantRun } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'
import { formatQuantMetricValue, metricNumber } from '@/utils/quantResearch'

interface HitRow { hitKey: string; run: QuantRun; rule: QuantRule; result: QuantResult }

const props = defineProps<{ rules: QuantRule[]; metrics: QuantMetric[]; industries: QuantIndustry[] }>()
const route = useRoute()
const initialRuleId = typeof route.query.ruleId === 'string' ? route.query.ruleId : props.rules.find((rule) => rule.ruleId === 'QR-MED-TRIGGER-V1')?.ruleId ?? props.rules[0]?.ruleId ?? ''
const ruleIds = ref<string[]>(initialRuleId ? [initialRuleId] : [])
const industryCodes = ref<string[]>([])
const dateRange = ref<[string, string] | null>(null)
const hitState = ref('ALL')
const passStates = ref<string[]>([])
const keyword = ref('')
const selectedRunId = ref(typeof route.query.runId === 'string' ? route.query.runId : '')
const metricDialogVisible = ref(false)
const hitTable = ref<TableInstance>()
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
const requestState = useRequest(async () => {
  const selectedRules = props.rules.filter((rule) => ruleIds.value.includes(rule.ruleId))
  const groups = await Promise.all(selectedRules.map(async (rule) => {
    const runs = await getQuantRuleRuns(rule.ruleId, 100)
    const filtered = runs.filter((run) => {
      if (selectedRunId.value && run.runId !== selectedRunId.value) return false
      if (industryCodes.value.length && !industryCodes.value.includes(run.industryCode)) return false
      if (dateRange.value && (run.tradeDate < dateRange.value[0] || run.tradeDate > dateRange.value[1])) return false
      return true
    })
    const details = await Promise.all(filtered.map((run) => getQuantRun(run.runId)))
    return { rule, details }
  }))
  const details = groups.flatMap((group) => group.details)
  const rows = groups.flatMap((group) => group.details.flatMap((detail) => detail.results.map((result) => ({ hitKey: `${detail.run.runId}-${result.code}`, run: detail.run, rule: group.rule, result }))))
  return { details, rows }
})
const data = computed(() => requestState.data.value)
const filteredRows = computed<HitRow[]>(() => (data.value?.rows ?? []).filter((row) => {
  if (hitState.value === 'HIT' && !row.result.triggered) return false
  if (hitState.value === 'MISS' && row.result.triggered) return false
  if (passStates.value.length) {
    const state = row.result.detail.passed === true ? 'PASS' : row.result.detail.passed === false ? 'FAIL' : 'UNKNOWN'
    if (!passStates.value.includes(state)) return false
  }
  const query = keyword.value.trim().toLowerCase()
  if (!query) return true
  return [row.rule.ruleName, row.rule.ruleId, row.run.runId, row.result.code, row.result.name].some((value) => value.toLowerCase().includes(query))
}))
const latestDataDate = computed(() => data.value?.details.map((detail) => detail.run.tradeDate).sort().at(-1) ?? '无记录')
const latestRunAt = computed(() => data.value?.details.map((detail) => detail.run.createdAt).sort().at(-1))
const emptyText = computed(() => {
  if (!data.value?.details.length) return '当前条件无运行记录；无运行记录不等于无命中'
  if (hitState.value === 'HIT') return '当前条件有运行记录，但没有命中结果'
  if (passStates.value.length) return '当前条件没有符合判定状态的候选记录'
  return '没有符合筛选条件的结果'
})
function metric(metricCode: string): QuantMetric | undefined { return props.metrics.find((item) => item.metricCode === metricCode) }
function metricLabel(metricCode: string): string {
  const definition = metric(metricCode)
  return definition ? `${definition.metricName}（${metricCode}）` : `${metricCode}（中文定义未提供）`
}
function conditionText(item: QuantResultItem): string {
  if (item.operator) return `${item.operator} ${metricNumber(item.threshold1)}${item.threshold2 === undefined ? '' : ` ～ ${metricNumber(item.threshold2)}`}`
  return item.direction ? `${item.direction} · 权重 ${item.weight ?? '--'}` : '未提供布尔条件'
}
function openMetric(row: HitRow, item: QuantResultItem): void {
  dialogMetric.value = metric(item.metricCode)
  dialogObservation.value = {
    code: row.result.code, name: row.result.name, tradeDate: row.run.tradeDate,
    value: item.value, percentile: item.percentile, direction: item.direction, weight: item.weight,
    operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2, pass: item.pass,
    sourceLabel: `${row.rule.ruleName} · ${row.run.runId}`,
  }
  metricDialogVisible.value = true
}
function changeRules(): void { selectedRunId.value = '' }
function toggleEvidence(row: HitRow): void { hitTable.value?.toggleRowExpansion(row) }
function passLabel(row: HitRow): string {
  if (row.result.detail.passed === true) return '通过'
  if (row.result.detail.passed === false) return '未通过'
  return row.rule.ruleType === 'SCORE' ? '评分排名，非布尔判定' : '信息不足'
}
onMounted(() => { if (ruleIds.value.length) void requestState.execute() })
</script>

<template>
  <section data-testid="quant-rule-hits-page">
    <el-alert title="规则运行来自手工 POST /quant/rules/{id}/run，不是 Flink 实时触发，也不会自动每日生成。数据日期、最近运行时间、无运行记录和无命中分别展示。" type="info" :closable="false" class="page-notice" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form label-position="top" @submit.prevent="requestState.execute">
        <div class="rule-hit-filters">
          <el-form-item label="规则（可搜索、多选）"><el-select v-model="ruleIds" multiple filterable collapse-tags collapse-tags-tooltip style="width: 100%" @change="changeRules"><el-option v-for="rule in props.rules" :key="rule.ruleId" :label="`${rule.ruleName}（${rule.ruleId}）`" :value="rule.ruleId" /></el-select></el-form-item>
          <el-form-item label="行业（多选）"><el-select v-model="industryCodes" multiple filterable collapse-tags style="width: 100%"><el-option v-for="industry in props.industries" :key="industry.industryCode" :label="`${industry.industryName}（${industry.industryCode}）`" :value="industry.industryCode" /></el-select></el-form-item>
          <el-form-item label="数据日期范围"><el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始日期" end-placeholder="结束日期" style="width: 100%" /></el-form-item>
          <el-form-item label="命中 / 入选状态"><el-radio-group v-model="hitState"><el-radio-button value="ALL">全部</el-radio-button><el-radio-button value="HIT">命中</el-radio-button><el-radio-button value="MISS">未命中</el-radio-button></el-radio-group></el-form-item>
          <el-form-item label="条件判定（多选）"><el-select v-model="passStates" multiple collapse-tags style="width: 100%"><el-option label="通过" value="PASS" /><el-option label="未通过" value="FAIL" /><el-option label="非布尔评分 / 信息不足" value="UNKNOWN" /></el-select></el-form-item>
          <el-form-item label="股票、规则或运行 ID"><el-input v-model="keyword" clearable placeholder="输入中文名称、股票代码或 QRUN ID" /></el-form-item>
        </div>
        <el-button native-type="submit" type="primary" :disabled="!ruleIds.length" :loading="requestState.loading.value">查询真实记录</el-button>
        <span class="rule-hit-limit">现有接口按每个规则最近 100 次 run 查询后筛选，不伪造服务端分页。</span>
      </el-form>
    </el-card>

    <div class="metric-grid rule-hit-summary">
      <div class="metric-card"><div class="metric-card__label">数据日期（最新）</div><div class="metric-card__value chain-time">{{ latestDataDate }}</div><div class="metric-card__hint">run.tradeDate</div></div>
      <div class="metric-card"><div class="metric-card__label">最近运行时间</div><div class="metric-card__value chain-time">{{ latestRunAt ? formatDateTime(latestRunAt) : '无记录' }}</div><div class="metric-card__hint">run.createdAt</div></div>
      <div class="metric-card"><div class="metric-card__label">运行记录</div><div class="metric-card__value">{{ data?.details.length ?? 0 }}</div><div class="metric-card__hint">不是自动日跑次数</div></div>
      <div class="metric-card"><div class="metric-card__label">候选 / 当前筛选</div><div class="metric-card__value">{{ data?.rows.length ?? 0 }} / {{ filteredRows.length }}</div><div class="metric-card__hint">逐股票结果，不是 run 数</div></div>
    </div>

    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!!data && filteredRows.length === 0" :empty-text="emptyText" @retry="requestState.execute">
      <el-card class="panel-card" shadow="never">
        <template #header><div class="panel-title">规则命中清单 / 审查 <small>展开每条候选查看实际值、阈值、权重与判定依据</small></div></template>
        <el-table ref="hitTable" :data="filteredRows" border stripe max-height="650" row-key="hitKey">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="rule-hit-evidence">
                <p><strong>{{ row.rule.ruleName }}</strong> · {{ row.rule.ruleId }} · v{{ row.run.ruleVersion }} · 数据日 {{ row.run.tradeDate }} · 最近运行 {{ formatDateTime(row.run.createdAt) }}</p>
                <el-table :data="row.result.detail.items" border size="small">
                  <el-table-column label="指标（中文名 / 代码）" min-width="205"><template #default="{ row: item }"><el-button link type="primary" @click="openMetric(row, item)">{{ metricLabel(item.metricCode) }}</el-button></template></el-table-column>
                  <el-table-column label="实际值" min-width="130" align="right"><template #default="{ row: item }"><el-button link type="primary" @click="openMetric(row, item)">{{ formatQuantMetricValue(metric(item.metricCode), item.value) }}</el-button></template></el-table-column>
                  <el-table-column label="条件 / 权重" min-width="160"><template #default="{ row: item }"><el-button link type="primary" @click="openMetric(row, item)">{{ conditionText(item) }}</el-button></template></el-table-column>
                  <el-table-column label="百分位" width="110" align="right"><template #default="{ row: item }">{{ formatPercent(item.percentile) }}</template></el-table-column>
                  <el-table-column label="条件判定" width="120"><template #default="{ row: item }"><el-tag v-if="item.pass !== undefined" :type="item.pass ? 'success' : 'danger'">{{ item.pass ? '通过' : '未通过' }}</el-tag><span v-else>非布尔评分项</span></template></el-table-column>
                </el-table>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="run.tradeDate" label="数据日期" width="110" />
          <el-table-column label="规则（中文名 / ID）" min-width="220"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.rule.ruleName }}</strong><span>{{ row.rule.ruleId }} · v{{ row.run.ruleVersion }}</span></div></template></el-table-column>
          <el-table-column label="股票" min-width="150"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.result.name }}</strong><span>{{ row.result.code }}</span></div></template></el-table-column>
          <el-table-column label="命中" width="90"><template #default="{ row }"><el-tag :type="row.result.triggered ? 'success' : 'info'">{{ row.rule.ruleType === 'SCORE' ? (row.result.triggered ? '入选 TopN' : '未入选') : (row.result.triggered ? '命中' : '未命中') }}</el-tag></template></el-table-column>
          <el-table-column label="条件判定" min-width="160"><template #default="{ row }">{{ passLabel(row) }}</template></el-table-column>
          <el-table-column label="评分" width="90" align="right"><template #default="{ row }">{{ row.result.score?.toFixed(2) ?? '--' }}</template></el-table-column>
          <el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag :status="row.run.status" /></template></el-table-column>
          <el-table-column label="证据项" width="85" align="right"><template #default="{ row }">{{ row.result.detail.items.length }}</template></el-table-column>
          <el-table-column label="判定依据" width="115"><template #default="{ row }"><el-button link type="primary" @click="toggleEvidence(row)">查看判定</el-button></template></el-table-column>
        </el-table>
      </el-card>
    </DataState>
    <QuantMetricEvidenceDialog v-model="metricDialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
</template>

<style scoped>
.rule-hit-filters { display: grid; grid-template-columns: minmax(280px, 1.4fr) minmax(210px, .8fr) minmax(260px, 1fr); gap: 0 16px; }
.rule-hit-limit { margin-left: 14px; color: #7a8798; font-size: 12px; }
.rule-hit-summary { margin-top: 18px; margin-bottom: 18px; }
.rule-hit-evidence { padding: 8px 18px; }
.rule-hit-evidence p { margin: 4px 0 12px; color: #52617d; font-size: 12px; }
@media (max-width: 1100px) { .rule-hit-filters { grid-template-columns: 1fr 1fr; } }
@media (max-width: 720px) { .rule-hit-filters { grid-template-columns: 1fr; } }
</style>
