<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getQuantRuleRuns, getQuantRules, getQuantRun } from '@/api/quant'
import type { QuantRun } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import MetricCard from '@/components/common/MetricCard.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber, formatPercent } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const selectedRuleId = ref('')
const selectedRunId = ref('')
const onlyTriggered = ref(false)
const rulesState = useRequest(getQuantRules)
const runsState = useRequest(getQuantRuleRuns)
const detailState = useRequest(getQuantRun)
const detail = computed(() => detailState.data.value)
const results = computed(() => detail.value?.results.filter((item) => !onlyTriggered.value || item.triggered) ?? [])
async function loadRun(runId: string, updateRoute = true): Promise<void> {
  selectedRunId.value = runId
  if (updateRoute) void router.replace({ query: { ruleId: selectedRuleId.value, runId } })
  await detailState.execute(runId)
}
async function selectRule(ruleId: string, preferredRunId = ''): Promise<void> {
  selectedRuleId.value = ruleId
  selectedRunId.value = ''
  detailState.reset()
  const runs = await runsState.execute(ruleId, 100)
  const selected = runs?.find((item) => item.runId === preferredRunId) ?? runs?.[0]
  if (selected) await loadRun(selected.runId)
  else void router.replace({ query: { ruleId } })
}
async function load(): Promise<void> {
  const rules = await rulesState.execute()
  if (!rules) return
  const queryRule = typeof route.query.ruleId === 'string' ? route.query.ruleId : ''
  const queryRun = typeof route.query.runId === 'string' ? route.query.runId : ''
  const ruleId = rules.find((item) => item.ruleId === queryRule)?.ruleId ?? rules.find((item) => item.ruleId === 'QR-MED-SCORE-V1')?.ruleId ?? rules[0]?.ruleId ?? ''
  if (ruleId) await selectRule(ruleId, queryRun)
}
function selectRun(run: QuantRun): void { void loadRun(run.runId) }
onMounted(load)
</script>

<template>
  <div class="page-stack">
    <PageHeader kicker="RESEARCH / RUN MATRIX" title="运行结果看板" description="复核真实股票池、命中排名和逐项指标贡献。运行与规则版本绑定，不对历史结果做二次包装。">
      <el-select :model-value="selectedRuleId" style="width: 290px" data-testid="run-rule-select" @update:model-value="selectRule">
        <el-option v-for="rule in rulesState.data.value ?? []" :key="rule.ruleId" :label="`${rule.ruleName} / ${rule.ruleType}`" :value="rule.ruleId" />
      </el-select>
    </PageHeader>
    <DataState :loading="rulesState.loading.value && !rulesState.data.value" :error="rulesState.error.value" @retry="load">
      <div v-if="detail" class="metric-grid run-metrics" data-testid="run-detail">
        <MetricCard label="UNIVERSE" code="股票池" :value="detail.run.universeSize" :hint="detail.run.industryCode" />
        <MetricCard label="HIT / TOP N" code="命中" :value="detail.run.hitCount" :hint="detail.run.topN ? `Top ${detail.run.topN}` : 'TRIGGER 命中'" />
        <MetricCard label="AVERAGE SCORE" code="平均分" :value="detail.run.avgScore?.toFixed(2) ?? '--'" hint="SCORE 规则汇总" />
        <MetricCard label="TRADE DATE" :code="`v${detail.run.ruleVersion}`" :value="detail.run.tradeDate" :hint="`${detail.run.status} · ${formatDateTime(detail.run.createdAt)}`" />
      </div>
      <div class="run-layout">
        <NovaPanel index="01" title="运行历史" :subtitle="`${runsState.data.value?.length ?? 0} RUNS / LIMIT 100`" flush>
          <DataState :loading="runsState.loading.value && !runsState.data.value" :error="runsState.error.value" :empty="!runsState.loading.value && !runsState.error.value && !runsState.data.value?.length" empty-text="该规则暂无运行历史" @retry="selectRule(selectedRuleId)">
            <div class="run-list">
              <button v-for="run in runsState.data.value ?? []" :key="run.runId" :class="{ 'is-active': selectedRunId === run.runId }" @click="selectRun(run)">
                <span class="run-list__date">{{ run.tradeDate }}<StatusTag :status="run.status" /></span>
                <span class="entry-id">{{ run.runId }}</span>
                <span class="run-list__stats"><small>命中 <b>{{ run.hitCount }}</b></small><small>股票池 <b>{{ run.universeSize }}</b></small><small>v{{ run.ruleVersion }}</small></span>
              </button>
            </div>
          </DataState>
        </NovaPanel>
        <NovaPanel index="02" title="排名与指标证据" :subtitle="`${results.length} / ${detail?.results.length ?? 0} ROWS`" flush>
          <template #extra><el-switch v-model="onlyTriggered" active-text="仅看命中 / TopN" /></template>
          <DataState :loading="detailState.loading.value && !detail" :error="detailState.error.value" :empty="!detailState.loading.value && !detailState.error.value && !detail" empty-text="请选择一次运行" @retry="selectedRunId && loadRun(selectedRunId)">
            <template v-if="detail">
              <div class="run-identity"><div><span class="kicker">SELECTED RUN</span><span class="entry-id" data-testid="selected-run-id">{{ detail.run.runId }}</span></div><span>{{ detail.run.ruleId }} / RULE v{{ detail.run.ruleVersion }}</span></div>
              <el-table :data="results" row-key="code" max-height="620" data-testid="run-results">
                <el-table-column type="expand">
                  <template #default="{ row }">
                    <div class="result-detail"><div class="result-detail__logic">LOGIC {{ row.detail.logic || '--' }} <StatusTag :status="row.detail.passed === undefined ? 'UNKNOWN' : row.detail.passed ? 'PASS' : 'FAIL'" /></div>
                      <el-table :data="row.detail.items" size="small">
                        <el-table-column prop="metricCode" label="指标" min-width="160"><template #default="scope"><span class="entry-id">{{ scope.row.metricCode }}</span></template></el-table-column>
                        <el-table-column label="原始值" min-width="120" align="right"><template #default="scope">{{ formatNumber(scope.row.value, 6) }}</template></el-table-column>
                        <el-table-column label="百分位" width="105" align="right"><template #default="scope">{{ formatPercent(scope.row.percentile) }}</template></el-table-column>
                        <el-table-column label="权重" width="90" align="right"><template #default="scope">{{ scope.row.weight ?? '--' }}</template></el-table-column>
                        <el-table-column label="条件 / 方向" min-width="170"><template #default="scope">{{ scope.row.operator ? `${scope.row.operator} ${scope.row.threshold1}${scope.row.threshold2 === undefined ? '' : ` ~ ${scope.row.threshold2}`}` : scope.row.direction || '--' }}</template></el-table-column>
                        <el-table-column label="通过" width="80"><template #default="scope"><StatusTag v-if="scope.row.pass !== undefined" :status="scope.row.pass ? 'PASS' : 'FAIL'" /><span v-else>--</span></template></el-table-column>
                      </el-table>
                    </div>
                  </template>
                </el-table-column>
                <el-table-column prop="rankNo" label="RANK" width="75" align="center"><template #default="{ row }"><span class="rank-number">{{ String(row.rankNo).padStart(2, '0') }}</span></template></el-table-column>
                <el-table-column label="标的" min-width="150"><template #default="{ row }"><strong class="instrument-name">{{ row.name }}</strong><div class="entry-id">{{ row.code }}</div></template></el-table-column>
                <el-table-column label="分数" min-width="180"><template #default="{ row }"><div v-if="row.score !== undefined" class="score-cell"><span>{{ row.score.toFixed(2) }}</span><div class="score-track"><span :style="{ width: `${Math.max(0, Math.min(100, row.score))}%` }" /></div></div><span v-else>--</span></template></el-table-column>
                <el-table-column label="命中" width="100"><template #default="{ row }"><StatusTag :status="row.triggered ? 'PASS' : 'SKIP'" /></template></el-table-column>
                <el-table-column label="指标明细" width="95" align="right"><template #default="{ row }">{{ row.detail.items.length }} 项</template></el-table-column>
              </el-table>
            </template>
          </DataState>
        </NovaPanel>
      </div>
    </DataState>
  </div>
</template>

<style scoped>
.run-metrics :deep(.metric-value) { font-size: 26px; }
.run-layout { display: grid; grid-template-columns: minmax(280px, .58fr) minmax(0, 1.42fr); gap: 20px; align-items: start; }
.run-list { max-height: 660px; overflow: auto; }
.run-list > button { display: flex; flex-direction: column; width: 100%; padding: 16px 18px; color: var(--text-secondary); text-align: left; background: transparent; border: 0; border-bottom: 1px solid var(--border-subtle); cursor: pointer; gap: 9px; }
.run-list > button:hover, .run-list > button.is-active { background: linear-gradient(90deg, rgba(var(--accent-primary-rgb), .1), transparent); }
.run-list > button.is-active { box-shadow: 2px 0 0 var(--accent-primary) inset; }
.run-list__date { display: flex; align-items: center; justify-content: space-between; color: var(--text-primary); font-family: var(--font-mono); font-size: 13px; }
.run-list__stats { display: flex; color: var(--text-muted); font-size: 9px; gap: 14px; }
.run-list__stats b { color: var(--text-secondary); font-family: var(--font-mono); font-weight: 400; }
.run-identity { display: flex; align-items: center; justify-content: space-between; padding: 14px 18px; background: rgba(var(--accent-primary-rgb), .035); border-bottom: 1px solid var(--border-subtle); color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.run-identity > div { display: flex; flex-direction: column; gap: 5px; }
.rank-number { color: var(--accent-primary); font-family: var(--font-mono); }
.instrument-name { display: block; margin-bottom: 4px; color: var(--text-primary); font-weight: 500; }
.score-cell { display: flex; align-items: center; gap: 12px; }
.score-cell > span { min-width: 44px; color: var(--text-primary); font-family: var(--font-mono); }
.result-detail { padding: 12px 22px 18px 64px; background: var(--surface-input); }
.result-detail__logic { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
@media (max-width: 1200px) { .run-layout { grid-template-columns: 1fr; } .run-list { display: grid; grid-template-columns: repeat(2, 1fr); max-height: 320px; } }
</style>
