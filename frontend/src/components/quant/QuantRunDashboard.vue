<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { getQuantRuleRuns, getQuantRun } from '@/api/quant'
import type { QuantRule, QuantRun } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'

const props = defineProps<{ rules: QuantRule[]; ruleId: string; runId: string; refreshKey: number }>()
const emit = defineEmits<{ selectRule: [string] }>()
const onlyTriggered = ref(false)
const requestState = useRequest(async (ruleId: string, runId?: string) => {
  const runs = await getQuantRuleRuns(ruleId, 100)
  const selected = runs.find((run) => run.runId === runId) ?? runs[0]
  const detail = selected ? await getQuantRun(selected.runId) : undefined
  return { runs, detail }
})
const data = computed(() => requestState.data.value)
const results = computed(() => data.value?.detail?.results.filter((item) => !onlyTriggered.value || item.triggered) ?? [])
function selectRun(run: QuantRun): void { void requestState.execute(props.ruleId, run.runId) }
function number(value: number | undefined): string { return value === undefined ? '--' : value.toLocaleString('zh-CN', { maximumFractionDigits: 6 }) }
watch(() => [props.ruleId, props.refreshKey], () => { if (props.ruleId) void requestState.execute(props.ruleId, props.runId) }, { immediate: true })
</script>

<template>
  <el-form inline class="filter-form"><el-form-item label="规则"><el-select :model-value="ruleId" style="width: 330px" @update:model-value="emit('selectRule', $event)"><el-option v-for="rule in rules" :key="rule.ruleId" :label="`${rule.ruleName}（${rule.ruleType}）`" :value="rule.ruleId" /></el-select></el-form-item></el-form>
  <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data?.runs.length && !requestState.loading.value" empty-text="该规则暂无运行历史" @retry="requestState.execute(ruleId, runId)">
    <template v-if="data?.detail">
      <div class="metric-grid"><div class="metric-card"><div class="metric-card__label">股票池</div><div class="metric-card__value">{{ data.detail.run.universeSize }}</div><div class="metric-card__hint">{{ data.detail.run.industryCode }}</div></div><div class="metric-card"><div class="metric-card__label">命中 / TopN</div><div class="metric-card__value">{{ data.detail.run.hitCount }}</div><div class="metric-card__hint">{{ data.detail.run.topN ? `Top ${data.detail.run.topN}` : 'TRIGGER 命中' }}</div></div><div class="metric-card"><div class="metric-card__label">平均分</div><div class="metric-card__value">{{ data.detail.run.avgScore?.toFixed(2) ?? '--' }}</div><div class="metric-card__hint">SCORE 规则汇总</div></div><div class="metric-card"><div class="metric-card__label">交易日 / 版本</div><div class="metric-card__value chain-time">{{ data.detail.run.tradeDate }}</div><div class="metric-card__hint">规则 v{{ data.detail.run.ruleVersion }} · {{ data.detail.run.status }}</div></div></div>
      <div class="quant-run-grid">
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">运行历史 <small>最近 {{ data.runs.length }} 次</small></div></template><el-table :data="data.runs" border stripe max-height="560" highlight-current-row @row-click="selectRun"><el-table-column prop="tradeDate" label="交易日" width="110" /><el-table-column prop="hitCount" label="命中" width="75" align="right" /><el-table-column label="时间" min-width="160"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column><el-table-column label="状态" width="90"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column></el-table></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">运行结果 <small>{{ results.length }} / {{ data.detail.results.length }} 行 · 展开查看逐项明细</small></div></template><div class="coverage-toolbar"><span class="entry-id">{{ data.detail.run.runId }}</span><el-switch v-model="onlyTriggered" active-text="仅看命中 / TopN" /></div><el-table :data="results" border stripe max-height="560" row-key="code"><el-table-column type="expand"><template #default="{ row }"><el-table :data="row.detail.items" border size="small" class="quant-result-detail"><el-table-column prop="metricCode" label="指标" min-width="150" /><el-table-column label="值" min-width="130" align="right"><template #default="scope">{{ number(scope.row.value) }}</template></el-table-column><el-table-column label="百分位" width="110" align="right"><template #default="scope">{{ scope.row.percentile === undefined ? '--' : formatPercent(scope.row.percentile) }}</template></el-table-column><el-table-column prop="weight" label="权重" width="90" align="right" /><el-table-column label="条件" min-width="180"><template #default="scope">{{ scope.row.operator ? `${scope.row.operator} ${scope.row.threshold1}${scope.row.threshold2 === undefined ? '' : ' ~ ' + scope.row.threshold2}` : scope.row.direction || '--' }}</template></el-table-column><el-table-column label="通过" width="80"><template #default="scope"><el-tag v-if="scope.row.pass !== undefined" :type="scope.row.pass ? 'success' : 'danger'">{{ scope.row.pass ? '是' : '否' }}</el-tag><span v-else>--</span></template></el-table-column></el-table></template></el-table-column><el-table-column prop="rankNo" label="排名" width="75" align="right" /><el-table-column prop="code" label="代码" width="100" /><el-table-column prop="name" label="名称" min-width="130" /><el-table-column label="分数" width="100" align="right"><template #default="{ row }">{{ row.score?.toFixed(2) ?? '--' }}</template></el-table-column><el-table-column label="命中" width="90" align="center"><template #default="{ row }"><el-tag :type="row.triggered ? 'success' : 'info'">{{ row.triggered ? '是' : '否' }}</el-tag></template></el-table-column><el-table-column label="明细项" width="90" align="right"><template #default="{ row }">{{ row.detail.items.length }}</template></el-table-column></el-table></el-card>
      </div>
    </template>
  </DataState>
</template>
