<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { getQuantRuleRuns } from '@/api/quant'
import type { QuantDecision, QuantRule, QuantRun } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import DecisionCreateFromRunDialog from '@/components/quant/DecisionCreateFromRunDialog.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ rules: QuantRule[]; ruleId: string; runId: string; refreshKey: number; canManage: boolean }>()
const emit = defineEmits<{ selectRule: [string] }>()
const router = useRouter()
const createVisible = ref(false)
const activeRunId = ref(props.runId)
const requestState = useRequest(getQuantRuleRuns)
const runs = computed(() => requestState.data.value ?? [])
const selectedRule = computed(() => props.rules.find((rule) => rule.ruleId === props.ruleId))
const selectedRun = computed(() => runs.value.find((run) => run.runId === activeRunId.value) ?? runs.value[0])
const failedRuns = computed(() => runs.value.filter((run) => run.status.includes('FAIL')).length)
const createDisabledReason = computed(() => {
  if (!props.canManage) return '需要 QUANT_MANAGE 权限才能创建 BUY 草案'
  if (!selectedRun.value) return '请先选择一个运行批次'
  if (selectedRun.value.status !== 'DONE') return '只有 DONE 批次可以创建 BUY 草案'
  if (selectedRun.value.hitCount <= 0) return '该批次没有入选或命中标的'
  return ''
})
function handleCreated(decision: QuantDecision): void {
  void router.push({ name: 'QuantDecisions', query: { type: 'BUY', decisionId: decision.decisionId } })
}
function selectRun(run: QuantRun): void { activeRunId.value = run.runId }
watch(() => [props.ruleId, props.refreshKey], () => {
  activeRunId.value = props.runId
  if (props.ruleId) void requestState.execute(props.ruleId, 100)
}, { immediate: true })
watch(() => props.runId, (runId) => { activeRunId.value = runId })
</script>

<template>
  <section data-testid="quant-run-tasks">
    <el-alert title="这里审查手工规则运行任务，不是实时 Flink 作业。运行看板与命中清单分开；当前契约没有任务耗时、失败详情或质量字段，不能用候选结果反推。" type="info" :closable="false" class="page-notice" />
    <el-form inline class="filter-form"><el-form-item label="规则（可搜索）"><el-select :model-value="ruleId" filterable style="width: 380px" @update:model-value="emit('selectRule', $event)"><el-option v-for="rule in rules" :key="rule.ruleId" :label="`${rule.ruleName}（${rule.ruleType} / ${rule.ruleId}）`" :value="rule.ruleId" /></el-select></el-form-item></el-form>
    <DataState :loading="requestState.loading.value && !requestState.data.value" :error="requestState.error.value" :empty="runs.length === 0 && !requestState.loading.value" empty-text="该规则无运行记录；无运行记录不等于无命中" @retry="requestState.execute(ruleId, 100)">
      <template v-if="selectedRun">
        <div class="metric-grid">
          <div class="metric-card"><div class="metric-card__label">运行记录</div><div class="metric-card__value">{{ runs.length }}</div><div class="metric-card__hint">每个规则最多读取 100 条</div></div>
          <div class="metric-card"><div class="metric-card__label">数据日期</div><div class="metric-card__value chain-time">{{ selectedRun.tradeDate }}</div><div class="metric-card__hint">与最近运行时间分开</div></div>
          <div class="metric-card"><div class="metric-card__label">最近运行时间</div><div class="metric-card__value chain-time">{{ formatDateTime(selectedRun.createdAt) }}</div><div class="metric-card__hint">手工 POST 触发</div></div>
          <div class="metric-card"><div class="metric-card__label">任务状态</div><div class="metric-card__value"><StatusTag :status="selectedRun.status" /></div><div class="metric-card__hint">失败状态 {{ failedRuns }} 条；错误详情未提供</div></div>
          <div class="metric-card"><div class="metric-card__label">耗时 / 质量</div><div class="metric-card__value">未提供</div><div class="metric-card__hint">等待任务与质量契约</div></div>
        </div>
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">任务与输出摘要 <small>{{ selectedRule?.ruleName ?? selectedRun.ruleId }} · {{ selectedRun.ruleId }} · v{{ selectedRun.ruleVersion }}</small></div></template>
          <el-descriptions :column="4" border size="small">
            <el-descriptions-item label="任务 / 批次 runId" :span="2"><code>{{ selectedRun.runId }}</code></el-descriptions-item>
            <el-descriptions-item label="行业">{{ selectedRun.industryCode }}</el-descriptions-item>
            <el-descriptions-item label="状态"><StatusTag :status="selectedRun.status" /></el-descriptions-item>
            <el-descriptions-item label="股票池">{{ selectedRun.universeSize }}</el-descriptions-item>
            <el-descriptions-item label="命中 / TopN">{{ selectedRun.hitCount }} / {{ selectedRun.topN ?? '非 SCORE' }}</el-descriptions-item>
            <el-descriptions-item label="平均分">{{ selectedRun.avgScore?.toFixed(2) ?? '不适用 / 未提供' }}</el-descriptions-item>
            <el-descriptions-item label="失败原因">未提供</el-descriptions-item>
            <el-descriptions-item label="开始 / 结束 / 耗时">未提供</el-descriptions-item>
            <el-descriptions-item label="覆盖率 / 缺失 / 质量" :span="2">未提供</el-descriptions-item>
            <el-descriptions-item label="数据版本 / 输入校验和" :span="2">未提供</el-descriptions-item>
          </el-descriptions>
          <div class="run-create-context"><span>创建来源：{{ selectedRule?.ruleName ?? selectedRun.ruleId }} · {{ selectedRun.runId }} · 数据日 {{ selectedRun.tradeDate }} · 入选/命中 {{ selectedRun.hitCount }} 只</span><small>{{ createDisabledReason || '从当前已选批次生成 BUY DRAFT；历史批次必须填写回补原因，不自动确认或下单。' }}</small></div>
          <div class="run-task-actions"><router-link :to="{ name: 'QuantRuleHits', query: { ruleId: selectedRun.ruleId, runId: selectedRun.runId } }"><el-button>打开该批次的命中审查</el-button></router-link><el-tooltip :content="createDisabledReason" :disabled="!createDisabledReason"><span><el-button type="primary" :disabled="!!createDisabledReason" @click="createVisible = true">用当前批次创建 BUY 草案</el-button></span></el-tooltip></div>
          <DecisionCreateFromRunDialog v-model="createVisible" :run="selectedRun" :rule="selectedRule" :can-manage="props.canManage" @created="handleCreated" />
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header><div class="panel-title">任务 / 批次历史 <small>数据日期、最近运行与状态分列</small></div></template>
          <el-table :data="runs" border stripe max-height="560" highlight-current-row @row-click="selectRun">
            <el-table-column label="任务 / 批次" min-width="230"><template #default="{ row }"><div class="subject-cell"><strong>{{ selectedRule?.ruleName ?? row.ruleId }}</strong><span class="entry-id">{{ row.runId }}</span></div></template></el-table-column>
            <el-table-column prop="tradeDate" label="数据日期" width="110" />
            <el-table-column label="最近运行时间" min-width="165"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column>
            <el-table-column label="状态" width="95"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
            <el-table-column label="耗时" width="100"><template #default>未提供</template></el-table-column>
            <el-table-column label="失败 / 质量" width="130"><template #default>未提供</template></el-table-column>
            <el-table-column label="命中审查" width="110"><template #default="{ row }"><router-link :to="{ name: 'QuantRuleHits', query: { ruleId: row.ruleId, runId: row.runId } }" class="panel-link">查看证据</router-link></template></el-table-column>
          </el-table>
        </el-card>
      </template>
    </DataState>
  </section>
</template>

<style scoped>
.run-create-context { display: flex; flex-direction: column; gap: 5px; margin-top: 16px; padding: 12px 14px; border: 1px solid var(--app-border); border-radius: 8px; background: #f7f9fd; color: #34425c; font-size: 12px; }
.run-create-context small { color: var(--app-muted); }
.run-task-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 12px; }
</style>
