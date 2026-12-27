<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDetailItem, ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getQuantIndustries, getQuantMetrics, getQuantRuleRuns, getQuantRules, getQuantRun } from '@/api/quant'
import type { QuantResult, QuantResultItem, QuantRun } from '@/api/quant'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber, formatPercent } from '@/utils/format'
import { conditionText, directionText, logicText, ruleTypeText, tradeDateText } from './model'

defineProps<ArchiveModuleProps>()

const selectedRuleId = ref('')
const selectedRunId = ref('')
const onlyTriggered = ref(false)
const catalogState = useRequest(async () => {
  const [rules, metrics, industries] = await Promise.all([getQuantRules(), getQuantMetrics(), getQuantIndustries()])
  return { rules, metrics, industries }
})
const runsState = useRequest(getQuantRuleRuns)
const detailState = useRequest(getQuantRun)
let ruleSequence = 0

const rules = computed(() => catalogState.data.value?.rules ?? [])
const runs = computed(() => runsState.data.value ?? [])
const detail = computed(() => detailState.data.value)
const selectedRule = computed(() => rules.value.find((rule) => rule.ruleId === selectedRuleId.value))
const metricMap = computed(() => new Map((catalogState.data.value?.metrics ?? []).map((metric) => [metric.metricCode, metric])))
const industryMap = computed(() => new Map((catalogState.data.value?.industries ?? []).map((industry) => [industry.industryCode, industry])))
const selectedIndustryName = computed(() => detail.value ? industryMap.value.get(detail.value.run.industryCode)?.industryName || '未登记行业' : selectedRule.value ? industryMap.value.get(selectedRule.value.industryCode)?.industryName || '未登记行业' : '--')
const results = computed(() => detail.value?.results.filter((result) => !onlyTriggered.value || result.triggered) ?? [])
const runDetails = computed<ArchiveDetailItem[]>(() => {
  if (!detail.value) return []
  const run = detail.value.run
  return [
    { label: '规则名称', value: selectedRule.value?.ruleName || '未登记规则' },
    { label: '研究交易日', value: tradeDateText(run.tradeDate) },
    { label: '行业范围', value: selectedIndustryName.value },
    { label: '规则版本', value: `v${run.ruleVersion}` },
    { label: '运行状态', value: run.status },
    { label: '运行创建时间', value: formatDateTime(run.createdAt) },
    { label: '规则 ID', value: run.ruleId, copy: true },
    { label: '运行 ID', value: run.runId, copy: true },
  ]
})

const runColumns: ArchiveRecordColumn<QuantRun>[] = [
  { key: 'tradeDate', label: '研究交易日', value: (row) => tradeDateText(row.tradeDate) },
  { key: 'status', label: '运行状态' },
  { key: 'ruleVersion', label: '规则版本', align: 'center', value: (row) => `v${row.ruleVersion}` },
  { key: 'universeSize', label: '股票池数量', align: 'right', value: (row) => `${row.universeSize} 只` },
  { key: 'hitCount', label: '命中数量', align: 'right', value: (row) => `${row.hitCount} 只` },
  { key: 'avgScore', label: '平均分数', align: 'right', value: (row) => formatNumber(row.avgScore) },
  { key: 'topN', label: '入选范围', align: 'right', value: (row) => row.topN === undefined ? '全部触发标的' : `前 ${row.topN} 名` },
  { key: 'createdAt', label: '运行创建时间', value: (row) => formatDateTime(row.createdAt) },
  { key: 'runId', label: '技术索引' },
]

const resultColumns: ArchiveRecordColumn<QuantResult>[] = [
  { key: 'rankNo', label: '排名', align: 'center', value: (row) => `第 ${row.rankNo} 名` },
  { key: 'name', label: '标的名称', value: (row) => row.name || '未命名标的' },
  { key: 'code', label: '证券代码' },
  { key: 'score', label: '评分', align: 'right', value: (row) => formatNumber(row.score) },
  { key: 'triggered', label: '运行结论' },
  { key: 'logic', label: '组合逻辑', value: (row) => logicText(row.detail.logic) },
  { key: 'passed', label: '逐项判定' },
  { key: 'items', label: '指标证据', align: 'right', value: (row) => `${row.detail.items.length} 项` },
]

const resultItemColumns: ArchiveRecordColumn<QuantResultItem>[] = [
  { key: 'metricName', label: '指标名称', value: (row) => metricMap.value.get(row.metricCode)?.metricName || '未登记指标' },
  { key: 'value', label: '原始值', align: 'right', value: (row) => formatNumber(row.value, 6) },
  { key: 'percentile', label: '横截面百分位', align: 'right', value: (row) => formatPercent(row.percentile) },
  { key: 'direction', label: '评分方向', value: (row) => directionText(row.direction) },
  { key: 'weight', label: '评分权重', align: 'right', value: (row) => row.weight === undefined ? '--' : `${formatNumber(row.weight, 4)} 分` },
  { key: 'condition', label: '触发条件与阈值', value: conditionText },
  { key: 'pass', label: '判定结果' },
  { key: 'metricCode', label: '指标代码' },
]

async function loadRun(runId: string): Promise<void> {
  selectedRunId.value = runId
  detailState.reset()
  await detailState.execute(runId)
}

async function selectRule(ruleId: string): Promise<void> {
  const current = ++ruleSequence
  selectedRuleId.value = ruleId
  selectedRunId.value = ''
  runsState.reset()
  detailState.reset()
  if (!ruleId) return
  const result = await runsState.execute(ruleId, 100)
  if (current !== ruleSequence || selectedRuleId.value !== ruleId) return
  const firstRun = result?.[0]
  if (firstRun) await loadRun(firstRun.runId)
}

async function load(): Promise<void> {
  ruleSequence += 1
  selectedRuleId.value = ''
  selectedRunId.value = ''
  runsState.reset()
  detailState.reset()
  const result = await catalogState.execute()
  if (!result) return
  const ruleId = result.rules.find((rule) => rule.ruleId === 'QR-MED-SCORE-V1')?.ruleId ?? result.rules[0]?.ruleId ?? ''
  await selectRule(ruleId)
}

onMounted(() => { void load() })
</script>

<template>
  <ArchiveModulePage
    class="quant-archive"
    data-testid="archive-domain-module"
    data-module-id="quant-runs"
    title="量化运行与排名档案"
    kicker="RUN MATRIX / ITEMIZED EVIDENCE"
    description="按规则中文名称和研究交易日查阅真实运行。排名、分数、命中结论与逐项指标均来自运行结果，技术编号只用于追溯。"
  >
    <template #actions><span class="archive-eyebrow">LIMIT 100 / NO PAGINATION</span><button class="archive-button" type="button" @click="load">重新读取</button></template>

    <ArchiveDataState :loading="catalogState.loading.value && !catalogState.data.value" :error="catalogState.error.value" :empty="Boolean(catalogState.data.value && rules.length === 0)" empty-text="暂无可查询运行历史的规则" @retry="load">
      <form class="quant-archive__toolbar" @submit.prevent="selectRule(selectedRuleId)">
        <label><span>研究规则</span><select v-model="selectedRuleId" data-testid="run-rule-select" @change="selectRule(selectedRuleId)"><option v-for="rule in rules" :key="rule.ruleId" :value="rule.ruleId">{{ rule.ruleName || '未命名规则' }} · {{ ruleTypeText(rule.ruleType) }} · v{{ rule.version }}</option></select></label>
        <button class="archive-button" type="submit" :disabled="!selectedRuleId || runsState.loading.value">读取运行历史</button>
        <span class="quant-archive__toolbar-note">每次最多读取 100 次运行<br />服务端限量查询，不伪造分页</span>
      </form>

      <ArchiveMetricGrid :columns="5">
        <ArchiveMetric label="研究规则" code="RULE" :value="selectedRule?.ruleName || '--'" :hint="selectedRule ? `${ruleTypeText(selectedRule.ruleType)} · v${selectedRule.version}` : '尚未选择规则'" />
        <ArchiveMetric label="研究交易日" code="TRADE DATE" :value="tradeDateText(detail?.run.tradeDate)" :hint="selectedIndustryName" />
        <ArchiveMetric label="股票池" code="UNIVERSE" :value="detail ? `${detail.run.universeSize} 只` : '--'" hint="本次运行的真实样本范围" />
        <ArchiveMetric label="命中数量" code="HIT / TOP N" :value="detail ? `${detail.run.hitCount} 只` : '--'" :hint="detail?.run.topN === undefined ? '触发结果' : `最多前 ${detail.run.topN} 名`" />
        <ArchiveMetric label="平均评分" code="AVERAGE SCORE" :value="formatNumber(detail?.run.avgScore)" hint="评分规则的运行汇总" />
      </ArchiveMetricGrid>

      <section class="archive-panel" data-testid="run-history">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">01 / RUN HISTORY</span><h2>{{ selectedRule?.ruleName || '运行历史' }}</h2><p>{{ runs.length }} 条真实记录 · LIMIT 100 · 非分页结果</p></div></header>
        <div class="archive-panel__body">
          <ArchiveDataState :loading="runsState.loading.value" :error="runsState.error.value" :empty="!runsState.loading.value && !runsState.error.value && runs.length === 0" empty-text="该规则暂无运行历史" @retry="selectRule(selectedRuleId)">
            <ArchiveRecordTable :rows="runs" :columns="runColumns" row-key="runId" @row-click="loadRun($event.runId)">
              <template #cell-tradeDate="{ row }"><button type="button" class="quant-archive__table-link" :class="{ 'is-active': selectedRunId === row.runId }" data-testid="run-record" @click.stop="loadRun(row.runId)"><strong>{{ tradeDateText(row.tradeDate) }}</strong><span class="quant-archive__secondary">{{ selectedRule?.ruleName || '研究运行' }}</span></button></template>
              <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
              <template #cell-runId="{ row }"><ArchiveTechnicalId label="运行 ID" :value="row.runId" /></template>
            </ArchiveRecordTable>
          </ArchiveDataState>
        </div>
      </section>

      <section class="archive-panel" data-testid="run-detail">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / RANKED RESULTS</span><h2>{{ selectedRule?.ruleName || '运行结果' }}<template v-if="detail"> · {{ tradeDateText(detail.run.tradeDate) }}</template></h2><p>展开任一标的可查看原始值、百分位、权重、阈值和判定结果。</p></div><label class="quant-archive__checkbox"><input v-model="onlyTriggered" type="checkbox" />仅看命中 / Top N</label></header>
        <div class="archive-panel__body quant-archive__section-stack">
          <ArchiveDataState :loading="detailState.loading.value" :error="detailState.error.value" :empty="!detailState.loading.value && !detailState.error.value && !detail" empty-text="从运行历史选择一次运行" @retry="selectedRunId && loadRun(selectedRunId)">
            <template v-if="detail">
              <ArchiveDetailGrid :items="runDetails" :columns="3" />
              <div class="quant-archive__notice">本次结果覆盖 {{ detail.run.universeSize }} 只标的，返回 {{ detail.results.length }} 条逐项结果；当前显示 {{ results.length }} 条。结果数量由真实接口决定，不补齐或截断成分页。</div>
              <ArchiveRecordTable :rows="results" :columns="resultColumns" row-key="code" expandable :empty-text="onlyTriggered ? '本次运行没有符合当前命中筛选的结果' : '本次运行没有逐项结果'" data-testid="run-results">
                <template #cell-name="{ row }"><strong>{{ row.name || '未命名标的' }}</strong><span class="quant-archive__secondary">第 {{ row.rankNo }} 名 · {{ formatNumber(row.score) }} 分</span></template>
                <template #cell-code="{ row }"><span class="quant-archive__mono">{{ row.code }}</span></template>
                <template #cell-triggered="{ row }"><ArchiveStatus :status="row.triggered ? 'PASS' : 'CANCELLED'" :label="row.triggered ? '命中 / 入选' : '未命中'" /></template>
                <template #cell-passed="{ row }"><ArchiveStatus v-if="row.detail.passed !== undefined" :status="row.detail.passed ? 'PASS' : 'FAIL'" /><span v-else>评分结果</span></template>
                <template #detail="{ row }">
                  <div class="quant-archive__subtable">
                    <h3 class="quant-archive__section-title"><span>{{ row.name || row.code }} · 第 {{ row.rankNo }} 名 · 逐项指标证据</span><small>{{ row.detail.items.length }} 项</small></h3>
                    <ArchiveRecordTable :rows="row.detail.items" :columns="resultItemColumns" row-key="metricCode" empty-text="该标的结果没有指标明细">
                      <template #cell-metricName="{ row: item }"><strong>{{ metricMap.get(item.metricCode)?.metricName || '未登记指标' }}</strong><span class="quant-archive__secondary">{{ metricMap.get(item.metricCode)?.description || '指标目录中没有说明' }}</span></template>
                      <template #cell-pass="{ row: item }"><ArchiveStatus v-if="item.pass !== undefined" :status="item.pass ? 'PASS' : 'FAIL'" /><span v-else>--</span></template>
                      <template #cell-metricCode="{ row: item }"><span class="quant-archive__mono">{{ item.metricCode }}</span></template>
                    </ArchiveRecordTable>
                  </div>
                </template>
              </ArchiveRecordTable>
            </template>
          </ArchiveDataState>
        </div>
      </section>
    </ArchiveDataState>
  </ArchiveModulePage>
</template>
