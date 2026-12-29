<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { getFeedbackGatePreview } from '@/api/feedback'
import type { GateCandidate } from '@/api/feedback'
import { getQuantRuleRuns } from '@/api/quant'
import type { QuantRule } from '@/api/quant'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import FeedbackWarnings from '@/components/feedback/FeedbackWarnings.vue'
import { useRequest } from '@/composables/useRequest'
import { formatPercent } from '@/utils/formatPercent'
import { formatMetricNumber } from '@/utils/feedbackFormat'

const props = defineProps<{ accountId: string; outcomeAsOf: string; rules: QuantRule[] }>()
const emit = defineEmits<{ loaded: [] }>()
const ruleId = ref(props.rules.find((rule) => rule.ruleId === 'QR-BANK-SCORE-V1')?.ruleId ?? props.rules[0]?.ruleId ?? '')
const gateDate = ref('')
const outcomeDate = ref(props.outcomeAsOf)
const threshold = ref(2)
const requestState = useRequest(getFeedbackGatePreview)
const runLoading = ref(false)
const runError = ref('')
const selectedCandidate = ref<GateCandidate>()
const detailVisible = ref(false)
const data = computed(() => requestState.data.value)
const error = computed(() => runError.value || requestState.error.value)

async function load(): Promise<void> {
  if (!props.accountId || !ruleId.value || !outcomeDate.value) return
  runError.value = ''
  runLoading.value = true
  try {
    if (!gateDate.value) {
      const runs = await getQuantRuleRuns(ruleId.value, 1)
      gateDate.value = runs[0]?.tradeDate ?? ''
    }
    if (!gateDate.value) { runError.value = '该规则没有可用运行批次，不能预览反馈闸门'; return }
    await requestState.execute({ accountId: props.accountId, ruleId: ruleId.value, date: gateDate.value, window: 20, lossStreakThreshold: threshold.value, outcomeAsOf: outcomeDate.value })
    emit('loaded')
  } catch (reason) { runError.value = getErrorMessage(reason) } finally { runLoading.value = false }
}
function selectRule(): void { gateDate.value = ''; void load() }
function openCandidate(candidate: GateCandidate): void { selectedCandidate.value = candidate; detailVisible.value = true }
function outcomeNetPnl(candidate: GateCandidate): number | null { return candidate.subsequentOutcome?.netPnl ?? null }
function blockReasonText(reason: GateCandidate['blockReasons'][number]): string { return typeof reason === 'string' ? reason : reason.message }
watch(() => [props.accountId, props.outcomeAsOf], ([, outcome]) => { outcomeDate.value = outcome; void load() }, { immediate: true })
</script>

<template>
  <section data-testid="feedback-gate-panel">
    <el-alert title="SHADOW ONLY · NOT PRODUCTION：只读候选级回看，不生成 BUY 决策、订单或凭证。阈值来自查询输入，未经验证，不是生产策略。" type="error" :closable="false" class="page-notice shadow-alert" data-testid="gate-shadow-alert" />
    <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="load">
      <el-form-item label="规则"><el-select v-model="ruleId" filterable style="width: 300px" @change="selectRule"><el-option v-for="rule in props.rules" :key="rule.ruleId" :label="`${rule.ruleName}（${rule.ruleId}）`" :value="rule.ruleId" /></el-select></el-form-item>
      <el-form-item label="运行日期"><el-date-picker v-model="gateDate" value-format="YYYY-MM-DD" placeholder="默认最近运行" style="width: 160px" /></el-form-item>
      <el-form-item label="回看截止"><el-date-picker v-model="outcomeDate" value-format="YYYY-MM-DD" style="width: 160px" /></el-form-item>
      <el-form-item label="连亏阈值"><el-input-number v-model="threshold" :min="1" :max="20" /></el-form-item>
      <el-form-item><el-button native-type="submit" type="primary" :loading="runLoading || requestState.loading.value" :disabled="!props.accountId || !ruleId || !outcomeDate">刷新 Shadow 预览</el-button></el-form-item>
    </el-form></el-card>
    <DataState :loading="(runLoading || requestState.loading.value) && !data" :error="error" :empty="!data && !runLoading && !requestState.loading.value && !error" empty-text="没有 Shadow 预览数据" @retry="load">
      <template v-if="data">
        <el-descriptions :column="4" border size="small" class="gate-context">
          <el-descriptions-item label="规则 / 版本">{{ data.ruleId }} / v{{ data.ruleVersion }}</el-descriptions-item>
          <el-descriptions-item label="运行批次">{{ data.runId }}</el-descriptions-item>
          <el-descriptions-item label="数据日 / TopN">{{ data.date }} / {{ data.topN }}</el-descriptions-item>
          <el-descriptions-item label="阈值">连续亏损 ≥ {{ data.thresholds.lossStreakThreshold }} · {{ data.thresholds.source }}</el-descriptions-item>
          <el-descriptions-item label="shadowOnly">{{ data.shadowOnly }}</el-descriptions-item>
          <el-descriptions-item label="productionPolicy">{{ data.productionPolicy }}</el-descriptions-item>
          <el-descriptions-item label="回看截止" :span="2">{{ data.outcomeAsOf }} · retrospectiveOnly=true</el-descriptions-item>
        </el-descriptions>
        <div class="gate-comparison-grid">
          <el-card shadow="never" class="comparison-card comparison-card--blocked"><span>被挡候选</span><strong>{{ data.comparison.blocked.candidateCount }}</strong><small>后续 review {{ data.comparison.blocked.reviewCount }} · 净盈亏 <MoneyText :value="data.comparison.blocked.netPnl" signed /> · 胜率 {{ formatPercent(data.comparison.blocked.winRate) }}</small></el-card>
          <el-card shadow="never" class="comparison-card"><span>未挡候选</span><strong>{{ data.comparison.unblocked.candidateCount }}</strong><small>后续 review {{ data.comparison.unblocked.reviewCount }} · 净盈亏 <MoneyText :value="data.comparison.unblocked.netPnl" signed /> · 胜率 {{ formatPercent(data.comparison.unblocked.winRate) }}</small></el-card>
          <el-card shadow="never" class="comparison-card comparison-card--note"><span>比较边界</span><strong>不是组合收益</strong><small>{{ data.comparison.basis }}</small></el-card>
        </div>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title"><span>候选闸门与后续结果</span><small>后续 review 是 retrospectiveOnly，不能当作当时可知</small></div></template>
          <el-table :data="data.candidates" border stripe row-key="code">
            <el-table-column label="候选" min-width="135"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.name }}</strong><span>{{ row.code }}</span></div></template></el-table-column>
            <el-table-column prop="rankNo" label="排名" width="70" align="right" />
            <el-table-column label="评分" width="85" align="right"><template #default="{ row }">{{ formatMetricNumber(row.score) }}</template></el-table-column>
            <el-table-column label="反馈样本" width="95" align="right"><template #default="{ row }">{{ row.feedback.sampleCount }}</template></el-table-column>
            <el-table-column label="连亏" width="75" align="right"><template #default="{ row }">{{ row.feedback.metrics.lossStreak ?? '--' }}</template></el-table-column>
            <el-table-column label="Shadow 判定" width="145"><template #default="{ row }"><el-tag :type="row.gateDecision === 'WOULD_BLOCK' ? 'danger' : row.gateDecision === 'WOULD_PASS' ? 'success' : 'info'">{{ row.gateDecision }}</el-tag></template></el-table-column>
            <el-table-column label="后续净盈亏" width="125" align="right"><template #default="{ row }"><MoneyText :value="outcomeNetPnl(row)" signed /></template></el-table-column>
            <el-table-column label="后续胜率" width="105" align="right"><template #default="{ row }">{{ formatPercent(row.subsequentOutcome?.winRate) }}</template></el-table-column>
            <el-table-column label="证据" width="90"><template #default="{ row }"><el-button link type="primary" @click="openCandidate(row)">查看</el-button></template></el-table-column>
          </el-table>
        </el-card>
        <FeedbackWarnings :items="data.warnings" title="Shadow 完整 warnings" />
      </template>
    </DataState>

    <el-drawer v-model="detailVisible" size="62%" direction="rtl" destroy-on-close :title="selectedCandidate ? `${selectedCandidate.code} ${selectedCandidate.name} · Shadow 证据` : 'Shadow 证据'">
      <template v-if="selectedCandidate">
        <el-alert title="候选时反馈与后续结果是两个时间段。后续 review 只用于 retrospective 回看，不是当时可知信息，也不是组合收益。" type="warning" :closable="false" class="page-notice" />
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="Shadow 判定">{{ selectedCandidate.gateDecision }}</el-descriptions-item>
          <el-descriptions-item label="评分 / 排名">{{ formatMetricNumber(selectedCandidate.score) }} / {{ selectedCandidate.rankNo }}</el-descriptions-item>
          <el-descriptions-item label="反馈 asOf">{{ selectedCandidate.feedback.asOfDate }}</el-descriptions-item>
          <el-descriptions-item label="反馈覆盖">{{ selectedCandidate.feedback.fromDate }} 至 {{ selectedCandidate.feedback.toDate }}</el-descriptions-item>
          <el-descriptions-item label="反馈样本">{{ selectedCandidate.feedback.sampleCount }}</el-descriptions-item>
          <el-descriptions-item label="连续亏损">{{ selectedCandidate.feedback.metrics.lossStreak ?? '--' }}</el-descriptions-item>
          <el-descriptions-item label="胜率">{{ formatPercent(selectedCandidate.feedback.metrics.winRate) }}</el-descriptions-item>
          <el-descriptions-item label="反馈净盈亏"><MoneyText :value="selectedCandidate.feedback.metrics.netPnl" signed /></el-descriptions-item>
          <el-descriptions-item label="止损次数 / 止损率">{{ selectedCandidate.feedback.metrics.stopLossCount ?? '--' }} / {{ formatPercent(selectedCandidate.feedback.metrics.pctStopped) }}</el-descriptions-item>
          <el-descriptions-item label="Profit Factor">{{ formatMetricNumber(selectedCandidate.feedback.metrics.profitFactor) }}</el-descriptions-item>
          <el-descriptions-item label="阻止原因" :span="2">{{ selectedCandidate.blockReasons.map(blockReasonText).join('；') || '--' }}</el-descriptions-item>
          <el-descriptions-item label="来源摘要" :span="2"><span class="entry-id">{{ selectedCandidate.feedback.sourceDigest }}</span></el-descriptions-item>
        </el-descriptions>
        <el-card class="panel-card gate-outcome-card" shadow="never"><template #header><div class="panel-title">后续结果 · retrospectiveOnly=true</div></template>
          <el-empty v-if="!selectedCandidate.subsequentOutcome" description="尚无后续 review；不能写成 0 收益" />
          <el-descriptions v-else :column="2" border size="small">
            <el-descriptions-item label="状态">{{ selectedCandidate.subsequentOutcome.status }}</el-descriptions-item>
            <el-descriptions-item label="review 数 / 盈利数">{{ selectedCandidate.subsequentOutcome.reviewCount }} / {{ selectedCandidate.subsequentOutcome.winCount }}</el-descriptions-item>
            <el-descriptions-item label="后续净盈亏"><MoneyText :value="selectedCandidate.subsequentOutcome.netPnl" signed /></el-descriptions-item>
            <el-descriptions-item label="后续胜率">{{ formatPercent(selectedCandidate.subsequentOutcome.winRate) }}</el-descriptions-item>
            <el-descriptions-item label="解释边界" :span="2">{{ selectedCandidate.subsequentOutcome.basis }}</el-descriptions-item>
          </el-descriptions>
        </el-card>
      </template>
    </el-drawer>
  </section>
</template>

<style scoped>
.shadow-alert { border: 2px solid #c45656; font-weight: 600; }
.gate-context { margin-bottom: 16px; }
.gate-comparison-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.comparison-card { display: flex; flex-direction: column; gap: 7px; padding: 14px; border: 1px solid var(--app-border); }
.comparison-card span { color: var(--app-muted); font-size: 12px; }
.comparison-card strong { color: #16233c; font-size: 22px; }
.comparison-card small { color: var(--app-muted); line-height: 1.5; }
.comparison-card--blocked { background: #fff3f0; }
.comparison-card--note { background: #fffaf0; }
.gate-outcome-card { margin-top: 18px; }
@media (max-width: 900px) { .gate-comparison-grid { grid-template-columns: 1fr; } }
</style>
