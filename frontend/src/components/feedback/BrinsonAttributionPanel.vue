<script setup lang="ts">
import type { BrinsonAttribution } from '@/api/evaluation'
import DataState from '@/components/common/DataState.vue'
import FeedbackWarnings from '@/components/feedback/FeedbackWarnings.vue'
import { formatPercent } from '@/utils/formatPercent'
import { formatMetricNumber } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ data?: BrinsonAttribution; loading?: boolean; error?: string }>(), { loading: false, error: '' })
const emit = defineEmits<{ retry: [] }>()
</script>

<template>
  <DataState :loading="props.loading" :error="props.error" :empty="!props.data && !props.loading" empty-text="当前区间没有 Brinson 归因数据" @retry="emit('retry')">
    <template v-if="props.data">
      <el-alert :title="`${props.data.benchmark.benchmarkName}：非官方、不可交易；成员静态于 ${props.data.benchmark.membershipAsOf}；收益为毛收益，未扣费。归因仅作诊断，不作为官方基准结论。`" type="warning" :closable="false" class="page-notice" data-testid="brinson-internal-benchmark" />
      <div class="brinson-grid">
        <div><span>组合累计收益</span><strong>{{ formatPercent(props.data.summary.portfolioReturnCompounded) }}</strong><small>{{ props.data.summary.usedDays }} 个可用日</small></div>
        <div><span>内部基准累计收益</span><strong>{{ formatPercent(props.data.summary.benchmarkReturnCompounded) }}</strong><small>{{ props.data.benchmark.benchmarkCode }}</small></div>
        <div><span>超额收益</span><strong>{{ formatPercent(props.data.summary.excessReturnCompounded) }}</strong><small>复合口径</small></div>
        <div><span>配置效应</span><strong>{{ formatPercent(props.data.summary.allocationEffect) }}</strong><small>allocation</small></div>
        <div><span>选股效应</span><strong>{{ formatPercent(props.data.summary.selectionEffect) }}</strong><small>selection</small></div>
        <div><span>交互效应</span><strong>{{ formatPercent(props.data.summary.interactionEffect) }}</strong><small>interaction</small></div>
        <div><span>总效应</span><strong>{{ formatPercent(props.data.summary.totalEffect) }}</strong><small>日度算术和</small></div>
        <div><span>链接差异</span><strong>{{ formatPercent(props.data.summary.linkingGap, 4) }}</strong><small>复合与算术口径差</small></div>
      </div>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title"><span>行业与现金拆解</span><small>权重、配置、选股、交互效应均来自真实响应</small></div></template>
        <el-table :data="props.data.sectors" border stripe row-key="industryCode">
          <el-table-column label="行业 / 现金" min-width="135"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.industryName }}</strong><span>{{ row.industryCode }}</span></div></template></el-table-column>
          <el-table-column label="组合平均权重" width="140" align="right"><template #default="{ row }">{{ formatPercent(row.averagePortfolioWeight) }}</template></el-table-column>
          <el-table-column label="基准权重" width="115" align="right"><template #default="{ row }">{{ formatPercent(row.averageBenchmarkWeight) }}</template></el-table-column>
          <el-table-column label="配置效应" width="125" align="right"><template #default="{ row }">{{ formatPercent(row.allocationEffect) }}</template></el-table-column>
          <el-table-column label="选股效应" width="125" align="right"><template #default="{ row }">{{ formatPercent(row.selectionEffect) }}</template></el-table-column>
          <el-table-column label="交互效应" width="125" align="right"><template #default="{ row }">{{ formatPercent(row.interactionEffect) }}</template></el-table-column>
          <el-table-column label="总效应" width="125" align="right"><template #default="{ row }">{{ formatPercent(row.totalEffect) }}</template></el-table-column>
          <el-table-column prop="days" label="天数" width="75" align="right" />
        </el-table>
      </el-card>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">方法与数据质量</div></template><el-descriptions :column="3" border size="small">
        <el-descriptions-item label="模型">{{ props.data.methodology.model }}</el-descriptions-item>
        <el-descriptions-item label="实际使用区间">{{ props.data.usedFromDate }} 至 {{ props.data.usedToDate }}</el-descriptions-item>
        <el-descriptions-item label="权重和范围">{{ formatMetricNumber(props.data.dataQuality.weightsMinSum, 4) }} 至 {{ formatMetricNumber(props.data.dataQuality.weightsMaxSum, 4) }}</el-descriptions-item>
        <el-descriptions-item label="权重口径" :span="2">{{ props.data.methodology.weightBasis }}</el-descriptions-item>
        <el-descriptions-item label="现金一致">{{ props.data.dataQuality.cashReconciles ? '是' : '否' }}</el-descriptions-item>
        <el-descriptions-item label="配置公式" :span="3">{{ props.data.methodology.allocation }}</el-descriptions-item>
        <el-descriptions-item label="选股公式" :span="3">{{ props.data.methodology.selection }}</el-descriptions-item>
        <el-descriptions-item label="交互公式" :span="3">{{ props.data.methodology.interaction }}</el-descriptions-item>
        <el-descriptions-item label="现金 sector" :span="3">{{ props.data.methodology.cashSector }}</el-descriptions-item>
        <el-descriptions-item v-for="item in props.data.dataQuality.skippedDates" :key="item.date" label="跳过日期" :span="3">{{ item.date }} · {{ item.reason }}</el-descriptions-item>
      </el-descriptions></el-card>
      <el-collapse class="brinson-daily"><el-collapse-item :title="`展开 ${props.data.daily.length} 条逐日归因（默认收起，避免长页面）`" name="daily">
        <el-table :data="props.data.daily" border stripe size="small" max-height="480">
          <el-table-column prop="tradeDate" label="交易日" width="110" />
          <el-table-column label="现金权重" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.cashWeight) }}</template></el-table-column>
          <el-table-column label="组合收益" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.portfolioReturn) }}</template></el-table-column>
          <el-table-column label="基准收益" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.benchmarkReturn) }}</template></el-table-column>
          <el-table-column label="配置" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.allocationEffect) }}</template></el-table-column>
          <el-table-column label="选股" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.selectionEffect) }}</template></el-table-column>
          <el-table-column label="交互" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.interactionEffect) }}</template></el-table-column>
          <el-table-column label="总效应" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.totalEffect) }}</template></el-table-column>
        </el-table>
      </el-collapse-item></el-collapse>
      <FeedbackWarnings :items="props.data.warnings" title="Brinson 完整 warnings（内部基准 / 静态成员 / 毛收益等）" />
    </template>
  </DataState>
</template>

<style scoped>
.brinson-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.brinson-grid > div { display: flex; flex-direction: column; gap: 5px; padding: 13px; border: 1px solid var(--app-border); border-radius: 8px; background: #f7f9fd; }
.brinson-grid span { color: var(--app-muted); font-size: 12px; }
.brinson-grid strong { color: #16233c; font-size: 20px; font-variant-numeric: tabular-nums; }
.brinson-grid small { color: var(--app-muted); font-size: 10px; }
.brinson-daily { margin-top: 18px; }
@media (max-width: 1000px) { .brinson-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 560px) { .brinson-grid { grid-template-columns: 1fr; } }
</style>
