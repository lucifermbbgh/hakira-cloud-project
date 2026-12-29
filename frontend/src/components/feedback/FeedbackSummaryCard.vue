<script setup lang="ts">
import type { FeedbackSummary } from '@/api/feedback'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import { formatPercent } from '@/utils/formatPercent'
import { formatMetricNumber } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ summary: FeedbackSummary; title: string; loading?: boolean; error?: string }>(), { loading: false, error: '' })
const emit = defineEmits<{ reviews: [FeedbackSummary]; retry: [] }>()
</script>

<template>
  <el-card class="panel-card feedback-summary-card" shadow="never" data-testid="feedback-summary-card">
    <template #header><div class="panel-title"><span>{{ props.title }}</span><el-button v-if="props.summary.sampleCount > 0" link type="primary" @click="emit('reviews', props.summary)">追溯 {{ props.summary.sampleCount }} 条来源</el-button></div></template>
    <DataState :loading="props.loading" :error="props.error" :empty="props.summary.status === 'NO_FEEDBACK_DATA'" empty-text="该范围在 20D 窗口内没有已闭合复盘，指标保持未提供，不显示 0% 胜率" @retry="emit('retry')">
      <div class="feedback-metric-grid">
        <div><span>复盘样本</span><strong>{{ props.summary.sampleCount }}</strong><small>{{ props.summary.fromDate }} 至 {{ props.summary.toDate }}</small></div>
        <div><span>胜率</span><strong>{{ formatPercent(props.summary.metrics.winRate) }}</strong><small>仅已闭合 review</small></div>
        <div><span>累计净盈亏</span><strong><MoneyText :value="props.summary.metrics.netPnl" signed /></strong><small>费后</small></div>
        <div><span>净收益率</span><strong>{{ formatPercent(props.summary.metrics.netReturn) }}</strong><small>买入金额及费用口径</small></div>
        <div><span>Profit Factor</span><strong>{{ formatMetricNumber(props.summary.metrics.profitFactor) }}</strong><small>盈利和 / 亏损绝对值</small></div>
        <div><span>平均盈利 / 亏损</span><strong><MoneyText :value="props.summary.metrics.avgWin" signed /> / <MoneyText :value="props.summary.metrics.avgLoss" signed /></strong><small>单次 review</small></div>
        <div><span>连续亏损</span><strong>{{ props.summary.metrics.lossStreak ?? '--' }}</strong><small>按 review_date 顺序</small></div>
        <div><span>最近亏损距今</span><strong>{{ props.summary.metrics.daysSinceLastLoss ?? '--' }}<template v-if="props.summary.metrics.daysSinceLastLoss !== null"> 交易日</template></strong><small>asOf {{ props.summary.asOfDate }}</small></div>
        <div><span>止损次数 / 止损率</span><strong>{{ props.summary.metrics.stopLossCount ?? '--' }} / {{ formatPercent(props.summary.metrics.pctStopped) }}</strong><small>STOP_LOSS 才计入</small></div>
      </div>
      <el-alert v-if="props.summary.metrics.stopLossCount === 0" title="当前源 review 的 exit_reason 全为 MANUAL，因此止损次数为 0；这不是系统未取到数据。其他 null 指标均显示 --。" type="info" :closable="false" class="page-notice" />
      <div class="feedback-digest"><span>来源摘要</span><code :title="props.summary.sourceDigest">{{ props.summary.sourceDigest }}</code></div>
    </DataState>
  </el-card>
</template>

<style scoped>
.feedback-summary-card { min-width: 0; }
.feedback-metric-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.feedback-metric-grid > div { display: flex; flex-direction: column; gap: 5px; padding: 12px; border: 1px solid var(--app-border); border-radius: 8px; background: #f7f9fd; }
.feedback-metric-grid span { color: var(--app-muted); font-size: 12px; }
.feedback-metric-grid strong { color: #16233c; font-size: 19px; font-variant-numeric: tabular-nums; }
.feedback-metric-grid small { color: var(--app-muted); font-size: 10px; }
.feedback-digest { display: flex; gap: 10px; margin-top: 12px; color: var(--app-muted); font-size: 11px; }
.feedback-digest code { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
@media (max-width: 900px) { .feedback-metric-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 560px) { .feedback-metric-grid { grid-template-columns: 1fr; } }
</style>
