<script setup lang="ts">
import { computed } from 'vue'
import type { EChartsOption } from 'echarts'

import type { PortfolioEvaluation } from '@/api/evaluation'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import FeedbackWarnings from '@/components/feedback/FeedbackWarnings.vue'
import { formatPercent } from '@/utils/formatPercent'
import { formatMetricNumber } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ data?: PortfolioEvaluation; loading?: boolean; error?: string }>(), { loading: false, error: '' })
const emit = defineEmits<{ retry: [] }>()
const chartOption = computed<EChartsOption>(() => ({
  color: ['#315efb', '#7aa2f7', '#9a60b4'],
  tooltip: { trigger: 'axis', valueFormatter: (value) => Number(value).toFixed(2) },
  legend: { top: 0 },
  grid: { left: 70, right: 24, top: 42, bottom: 58 },
  xAxis: { type: 'category', data: props.data?.daily.map((item) => item.date) ?? [], axisLabel: { rotate: 28 } },
  yAxis: { type: 'value', name: '金额（元）', scale: true },
  series: [
    { name: '账户权益', type: 'line', smooth: true, showSymbol: false, data: props.data?.daily.map((item) => item.equity) ?? [] },
    { name: '现金', type: 'line', smooth: true, showSymbol: false, data: props.data?.daily.map((item) => item.cash) ?? [] },
    { name: '持仓市值', type: 'line', smooth: true, showSymbol: false, data: props.data?.daily.map((item) => item.positionValue) ?? [] },
  ],
}))
</script>

<template>
  <DataState :loading="props.loading" :error="props.error" :empty="!props.data && !props.loading" empty-text="当前区间没有组合评价数据" @retry="emit('retry')">
    <template v-if="props.data">
      <el-alert :title="`${props.data.sampleDays} 个交易日的短样本：年化收益、Sharpe、Sortino、Calmar 和 IR 仅作信息性评价，不是预测；期初 1.9M 注入计入 opening equity，不计为收益。`" type="warning" :closable="false" class="page-notice" data-testid="evaluation-short-sample" />
      <div class="evaluation-grid">
        <div><span>TWR</span><strong>{{ formatPercent(props.data.metrics.twr) }}</strong><small>时间加权收益</small></div>
        <div><span>年化收益 / 波动</span><strong>{{ formatPercent(props.data.metrics.annualizedReturn) }} / {{ formatPercent(props.data.metrics.annualizedVolatility) }}</strong><small>252 日机械年化</small></div>
        <div><span>Sharpe / Sortino</span><strong>{{ formatMetricNumber(props.data.metrics.sharpeRatio, 3) }} / {{ formatMetricNumber(props.data.metrics.sortinoRatio, 3) }}</strong><small>riskFreeRate={{ props.data.assumptions.riskFreeRateAnnual }}</small></div>
        <div><span>Calmar</span><strong>{{ formatMetricNumber(props.data.metrics.calmarRatio, 3) }}</strong><small>短样本仅供参考</small></div>
        <div><span>最大回撤</span><strong>{{ formatPercent(props.data.metrics.maxDrawdown) }}</strong><small>{{ props.data.metrics.maxDrawdownDurationDays ?? '--' }} 个交易日</small></div>
        <div><span>基准 TWR</span><strong>{{ formatPercent(props.data.metrics.benchmarkTwr) }}</strong><small>{{ props.data.benchmark.benchmarkCode }}</small></div>
        <div><span>超额收益</span><strong>{{ formatPercent(props.data.metrics.excessReturn) }}</strong><small>年化 {{ formatPercent(props.data.metrics.annualizedExcessReturn) }}</small></div>
        <div><span>Information Ratio</span><strong>{{ formatMetricNumber(props.data.metrics.informationRatio, 3) }}</strong><small>短样本 IR，不是预测</small></div>
      </div>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title"><span>账户权益曲线</span><small>{{ props.data.fromDate }} 至 {{ props.data.toDate }} · 每日日终权益</small></div></template><BaseChart v-if="props.data.daily.length" :option="chartOption" class="evaluation-chart" /><el-empty v-else description="无逐日权益数据" /></el-card>
      <div class="evaluation-detail-grid">
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">数据质量与资本口径</div></template><el-descriptions :column="2" border size="small">
          <el-descriptions-item label="期初权益"><MoneyText :value="props.data.opening.equity" /></el-descriptions-item>
          <el-descriptions-item label="期末权益"><MoneyText :value="props.data.closing.equity" /></el-descriptions-item>
          <el-descriptions-item label="重算现金 / 账户现金"><MoneyText :value="props.data.dataQuality.computedCash" /> / <MoneyText :value="props.data.dataQuality.accountCash" /></el-descriptions-item>
          <el-descriptions-item label="现金一致">{{ props.data.dataQuality.cashReconciles ? '是' : '否' }}</el-descriptions-item>
          <el-descriptions-item label="成交记录">{{ props.data.dataQuality.fillCount }}</el-descriptions-item>
          <el-descriptions-item label="行情 / 基准缺失">{{ props.data.dataQuality.priceMissingCount }} / {{ props.data.dataQuality.benchmarkMissingCount }}</el-descriptions-item>
          <el-descriptions-item label="收益口径" :span="2">{{ props.data.assumptions.returnBasis }}</el-descriptions-item>
          <el-descriptions-item label="资本注入处理" :span="2">{{ props.data.assumptions.capitalInjectionTreatment }}</el-descriptions-item>
        </el-descriptions></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">资本流 <small>{{ props.data.capitalFlows.length }} 条</small></div></template><el-table :data="props.data.capitalFlows" border stripe size="small">
          <el-table-column prop="entryDate" label="日期" width="105" />
          <el-table-column prop="voucherNo" label="凭证" min-width="145" />
          <el-table-column label="金额" width="120" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column>
          <el-table-column prop="treatment" label="处理" min-width="225" show-overflow-tooltip />
        </el-table></el-card>
      </div>
      <FeedbackWarnings :items="props.data.warnings" title="评估 v2 完整 warnings" />
    </template>
  </DataState>
</template>

<style scoped>
.evaluation-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.evaluation-grid > div { display: flex; flex-direction: column; gap: 5px; padding: 13px; border: 1px solid var(--app-border); border-radius: 8px; background: #f7f9fd; }
.evaluation-grid span { color: var(--app-muted); font-size: 12px; }
.evaluation-grid strong { color: #16233c; font-size: 19px; font-variant-numeric: tabular-nums; }
.evaluation-grid small { color: var(--app-muted); font-size: 10px; }
.evaluation-chart { height: 330px; }
.evaluation-detail-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 18px; margin-top: 18px; }
@media (max-width: 1000px) { .evaluation-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .evaluation-detail-grid { grid-template-columns: 1fr; } }
@media (max-width: 560px) { .evaluation-grid { grid-template-columns: 1fr; } }
</style>
