<script setup lang="ts">
import dayjs from 'dayjs'
import type { EChartsOption } from 'echarts'
import { computed, onMounted, ref } from 'vue'

import { getQuantMembers, getQuantMetricSeries, getQuantMetricValues, getQuantRuleRuns, getQuantRun } from '@/api/quant'
import type { QuantIndustry, QuantMetric, QuantMetricObservation, QuantRule } from '@/api/quant'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import QuantMetricParameterEditor from '@/components/quant/QuantMetricParameterEditor.vue'
import { useRequest } from '@/composables/useRequest'
import { formatAmount } from '@/utils/formatAmount'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'
import { metricNumber } from '@/utils/quantResearch'

const props = defineProps<{ metrics: QuantMetric[]; industries: QuantIndustry[]; rules: QuantRule[] }>()
const selectedMetricCode = ref(props.metrics[0]?.metricCode ?? '')
const selectedIndustry = ref(props.industries.find((item) => item.industryCode === 'SW21-MED')?.industryCode ?? props.industries[0]?.industryCode ?? '')
const selectedCode = ref('')
const tradeDate = ref(dayjs().format('YYYY-MM-DD'))
const cumulative = ref(false)
const queryDays = ref(90)
const activeDefinition = ref('parameters')
const metricDialogVisible = ref(false)
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
const scoreRules = computed(() => props.rules.filter((rule) => rule.ruleType === 'SCORE'))
const selectedRuleId = ref(scoreRules.value.find((rule) => rule.ruleId === 'QR-MED-SCORE-V1')?.ruleId ?? scoreRules.value[0]?.ruleId ?? '')
const selectedMetric = computed(() => props.metrics.find((metric) => metric.metricCode === selectedMetricCode.value))
const membersState = useRequest(getQuantMembers)
const evidenceState = useRequest(async (metricCode: string, code: string, date: string, withCumulative: boolean, ruleId: string) => {
  const [values, series, runs] = await Promise.all([
    getQuantMetricValues(date, code),
    getQuantMetricSeries({ metricCode, code, from: dayjs(date).subtract(queryDays.value, 'day').format('YYYY-MM-DD'), to: date, cumulative: withCumulative }),
    ruleId ? getQuantRuleRuns(ruleId, 100) : Promise.resolve([]),
  ])
  const run = runs.find((item) => item.tradeDate === date) ?? runs[0]
  const runDetail = run ? await getQuantRun(run.runId) : undefined
  return { values, series, runDetail }
})
const data = computed(() => evidenceState.data.value)
const currentValue = computed(() => data.value?.values.find((item) => item.metricCode === selectedMetricCode.value))
const latestSeries = computed(() => data.value?.series.at(-1))
const crossSectionRows = computed(() => data.value?.runDetail?.results.flatMap((result) => {
  const item = result.detail.items.find((entry) => entry.metricCode === selectedMetricCode.value)
  return item ? [{ code: result.code, name: result.name, rankNo: result.rankNo, score: result.score, value: item.value, percentile: item.percentile, direction: item.direction, weight: item.weight, operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2, pass: item.pass }] : []
}) ?? [])
const chartOption = computed<EChartsOption>(() => ({
  grid: { left: 64, right: 24, top: 32, bottom: 40 },
  tooltip: { trigger: 'axis' },
  xAxis: { type: 'category', data: data.value?.series.map((item) => item.tradeDate) ?? [] },
  yAxis: { type: 'value', scale: true, name: selectedMetric.value?.unit ?? '' },
  series: [{ name: cumulative.value ? '累计和' : selectedMetric.value?.metricCode, type: 'line', showSymbol: true, connectNulls: false, data: data.value?.series.map((item) => cumulative.value ? item.cumulativeValue : item.value) ?? [] }],
}))
function formatValue(value: number | null | undefined): string {
  if (selectedMetric.value?.unit === 'ratio') return formatPercent(value, 4)
  if (selectedMetric.value?.unit === 'CNY') return formatAmount(value)
  return metricNumber(value, selectedMetric.value?.unit)
}
function openMetric(metricCode: string, observation: QuantMetricObservation = {}): void {
  dialogMetric.value = props.metrics.find((metric) => metric.metricCode === metricCode)
  dialogObservation.value = { sourceLabel: '指标目录与真实观测', ...observation }
  metricDialogVisible.value = true
}
function changeQueryDays(value: number): void {
  queryDays.value = value
  load()
}
function load(): void {
  if (selectedMetricCode.value && selectedCode.value) {
    void evidenceState.execute(selectedMetricCode.value, selectedCode.value, tradeDate.value, cumulative.value, selectedRuleId.value)
  }
}
function selectMetric(metricCode: string): void {
  selectedMetricCode.value = metricCode
  load()
}
async function loadMembers(): Promise<void> {
  if (!selectedIndustry.value) return
  selectedCode.value = ''
  evidenceState.reset()
  const members = await membersState.execute(selectedIndustry.value)
  selectedCode.value = members?.find((member) => member.code === '000423')?.code ?? members?.[0]?.code ?? ''
  load()
}
onMounted(loadMembers)
</script>

<template>
  <section v-if="selectedMetric" class="quant-metrics" data-testid="quant-metrics-page">
    <div class="quant-metrics__layout">
      <el-card class="panel-card" shadow="never">
        <template #header><div class="panel-title">指标目录 <small>{{ props.metrics.length }} 个真实定义</small></div></template>
        <el-table :data="props.metrics" border stripe height="540" highlight-current-row row-key="metricCode" @row-click="(row: QuantMetric) => selectMetric(row.metricCode)">
          <el-table-column label="指标" min-width="170"><template #default="{ row }"><div class="subject-cell"><el-button link type="primary" class="metric-link" @click.stop="openMetric(row.metricCode)">{{ row.metricName }}</el-button><span>{{ row.metricCode }}</span></div></template></el-table-column>
          <el-table-column prop="category" label="分类" width="90" />
          <el-table-column prop="version" label="版本" width="65" />
        </el-table>
      </el-card>
      <div>
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">{{ selectedMetric.metricName }} <small>{{ selectedMetric.metricCode }} · {{ selectedMetric.version }}</small></div></template>
          <el-tabs v-model="activeDefinition" class="metric-definition-tabs">
            <el-tab-pane label="真实定义" name="definition">
              <el-descriptions :column="3" border size="small">
                <el-descriptions-item label="公式" :span="2"><code>{{ selectedMetric.formula || '--' }}</code></el-descriptions-item>
                <el-descriptions-item label="窗口">{{ selectedMetric.windowDays }} 个交易日</el-descriptions-item>
                <el-descriptions-item label="分类 / 方向">{{ selectedMetric.category }} / {{ selectedMetric.direction }}</el-descriptions-item>
                <el-descriptions-item label="单位">{{ selectedMetric.unit || '--' }}</el-descriptions-item>
                <el-descriptions-item label="状态">{{ selectedMetric.status || '--' }}</el-descriptions-item>
                <el-descriptions-item label="计算频率">未提供</el-descriptions-item>
                <el-descriptions-item label="定义 as-of">未提供</el-descriptions-item>
                <el-descriptions-item label="数据来源">未提供</el-descriptions-item>
                <el-descriptions-item label="说明" :span="3">{{ selectedMetric.description || '--' }}</el-descriptions-item>
              </el-descriptions>
            </el-tab-pane>
            <el-tab-pane label="参数化配置" name="parameters">
              <QuantMetricParameterEditor :metric="selectedMetric" @observe-days="changeQueryDays" />
            </el-tab-pane>
          </el-tabs>
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header><div class="panel-title">真实指标证据 <small>单日值 · 时间序列 · 规则横截面</small></div></template>
          <el-form inline @submit.prevent="load">
            <el-form-item label="行业"><el-select v-model="selectedIndustry" style="width: 180px" @change="loadMembers"><el-option v-for="item in props.industries" :key="item.industryCode" :label="item.industryName" :value="item.industryCode" /></el-select></el-form-item>
            <el-form-item label="标的"><el-select v-model="selectedCode" data-testid="metric-code-select" filterable style="width: 190px" :loading="membersState.loading.value" @change="load"><el-option v-for="item in membersState.data.value ?? []" :key="item.code" :label="`${item.code} ${item.name}`" :value="item.code" /></el-select></el-form-item>
            <el-form-item label="交易日"><el-date-picker v-model="tradeDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 150px" /></el-form-item>
            <el-form-item><el-button native-type="submit" type="primary" :disabled="!selectedCode">查询</el-button></el-form-item>
          </el-form>
          <DataState :loading="evidenceState.loading.value && !data" :error="evidenceState.error.value" :empty="!data && !evidenceState.loading.value" empty-text="请选择标的后查询真实指标" @retry="load">
            <template v-if="data">
              <div class="quant-metrics__facts">
                <div><span>当前交易日值</span><strong v-if="currentValue?.value !== null && currentValue?.value !== undefined"><el-button link type="primary" class="metric-value-link" @click="openMetric(selectedMetric.metricCode, { code: selectedCode, name: membersState.data.value?.find((item) => item.code === selectedCode)?.name, tradeDate, value: currentValue.value, sourceLabel: 'GET /quant/metrics/values' })"><MoneyText v-if="selectedMetric.unit === 'CNY'" :value="currentValue.value" /><template v-else>{{ formatValue(currentValue.value) }}</template></el-button></strong><strong v-else>未提供</strong><small>{{ tradeDate }}</small></div>
                <div><span>时间序列样本</span><strong>{{ data.series.length }}</strong><small>实际存在值的交易日，非连续日历</small></div>
                <div><span>最近计算时间</span><strong class="quant-metrics__time">{{ latestSeries?.computedAt ? formatDateTime(latestSeries.computedAt) : '未提供' }}</strong><small>{{ latestSeries?.tradeDate ?? '暂无序列值' }}</small></div>
              </div>
              <div class="coverage-toolbar"><strong>时间序列</strong><el-switch v-model="cumulative" active-text="累计和" @change="load" /></div>
              <el-alert v-if="cumulative" title="cumulativeValue 是接口对区间原值的逐点算术累计和，不是复合累计收益；区间只有实际入库的交易日。" type="info" :closable="false" class="page-notice" />
              <DataState :loading="evidenceState.loading.value" :error="''" :empty="data.series.length === 0" empty-text="该区间暂无真实指标序列">
                <BaseChart :option="chartOption" />
              </DataState>
              <div class="coverage-toolbar reconcile-panel"><strong>规则运行中的横截面证据</strong><el-select v-model="selectedRuleId" style="width: 280px" @change="load"><el-option v-for="rule in scoreRules" :key="rule.ruleId" :label="rule.ruleName" :value="rule.ruleId" /></el-select></div>
              <template v-if="data.runDetail">
                <el-alert :title="`规则 ${data.runDetail.run.ruleId} v${data.runDetail.run.ruleVersion} · ${data.runDetail.run.tradeDate} · ${data.runDetail.run.runId}`" type="info" :closable="false" class="page-notice" />
                <p class="text-muted">排名是该 SCORE 规则的综合评分排名，百分位是该指标在同日股票池中的横截面百分位；不是单指标独立排名。</p>
                <el-table :data="crossSectionRows" border stripe max-height="360" :row-class-name="({ row }: { row: { code: string } }) => row.code === selectedCode ? 'is-selected-run' : ''">
                  <el-table-column prop="rankNo" label="评分排名" width="90" align="right" />
                  <el-table-column prop="code" label="代码" width="100" />
                  <el-table-column prop="name" label="名称" min-width="120" />
                  <el-table-column label="综合分" width="95" align="right"><template #default="{ row }">{{ row.score?.toFixed(2) ?? '--' }}</template></el-table-column>
                  <el-table-column label="指标原值（点击复核）" min-width="150" align="right"><template #default="{ row }"><el-button link type="primary" @click="openMetric(selectedMetric.metricCode, { code: row.code, name: row.name, tradeDate: data.runDetail?.run.tradeDate, value: row.value, percentile: row.percentile, direction: row.direction, weight: row.weight, pass: row.pass, operator: row.operator, threshold1: row.threshold1, threshold2: row.threshold2, sourceLabel: `真实规则运行 ${data.runDetail?.run.runId}` })">{{ formatValue(row.value) }}</el-button></template></el-table-column>
                  <el-table-column label="横截面百分位" min-width="135" align="right"><template #default="{ row }">{{ formatPercent(row.percentile) }}</template></el-table-column>
                  <el-table-column label="规则权重" width="95" align="right"><template #default="{ row }"><el-button link type="primary" @click="openMetric(selectedMetric.metricCode, { code: row.code, name: row.name, tradeDate: data.runDetail?.run.tradeDate, value: row.value, percentile: row.percentile, direction: row.direction, weight: row.weight, sourceLabel: `真实规则运行 ${data.runDetail?.run.runId}` })">{{ row.weight ?? '--' }}</el-button></template></el-table-column>
                </el-table>
              </template>
              <el-empty v-else description="该规则暂无运行横截面证据" />
            </template>
          </DataState>
        </el-card>
      </div>
    </div>
    <el-card class="panel-card reconcile-panel" shadow="never">
      <template #header><div class="panel-title">计算任务、新鲜度与质量 <small>只展示接口已提供的证据</small></div></template>
      <el-descriptions :column="4" border size="small">
        <el-descriptions-item label="最近计算时间">{{ latestSeries?.computedAt ? formatDateTime(latestSeries.computedAt) : '未提供' }}</el-descriptions-item>
        <el-descriptions-item label="计算批次 ID">未提供</el-descriptions-item>
        <el-descriptions-item label="质量状态">未提供</el-descriptions-item>
        <el-descriptions-item label="覆盖率 / 缺失数">未提供</el-descriptions-item>
      </el-descriptions>
      <p class="text-muted">不能用规则运行状态代替指标计算任务，也不能用单股有值推断全股票池质量。待后端提供批次、质量和单指标独立排名契约后接入。</p>
    </el-card>
    <QuantMetricEvidenceDialog v-model="metricDialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
  <el-empty v-else description="暂无指标定义" />
</template>

<style scoped>
.quant-metrics__layout { display: grid; grid-template-columns: minmax(300px, .55fr) minmax(650px, 1.45fr); gap: 18px; align-items: start; }
.quant-metrics__facts { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.quant-metrics__facts > div { display: flex; flex-direction: column; gap: 5px; padding: 14px; border: 1px solid #e1e8f2; border-radius: 8px; background: #f8faff; }
.quant-metrics__facts span, .quant-metrics__facts small { color: #7a8798; font-size: 12px; }
.quant-metrics__facts strong { font-size: 22px; }
.quant-metrics__facts .quant-metrics__time { font-size: 14px; }
.metric-link { height: auto; padding: 0; justify-content: flex-start; }
.metric-value-link { height: auto; padding: 0; font-size: inherit; font-weight: 700; }
@media (max-width: 1200px) { .quant-metrics__layout { grid-template-columns: 1fr; } }
@media (max-width: 760px) { .quant-metrics__facts { grid-template-columns: 1fr; } }
</style>
