<script setup lang="ts">
import type { TcaSummary } from '@/api/evaluation'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import FeedbackWarnings from '@/components/feedback/FeedbackWarnings.vue'
import { formatPercent } from '@/utils/formatPercent'
import { formatBps, formatMetricNumber } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ data?: TcaSummary; loading?: boolean; error?: string }>(), { loading: false, error: '' })
const emit = defineEmits<{ retry: [] }>()
</script>

<template>
  <DataState :loading="props.loading" :error="props.error" :empty="!props.data && !props.loading" empty-text="当前区间没有策略订单执行质量数据" @retry="emit('retry')">
    <template v-if="props.data">
      <el-alert title="asOf 仅按 trade_date 截断，订单状态为当前快照，未重建历史状态。NEXT_OPEN 的 0 bps 是日线 open 约定；INTRADAY_BF 无独立执行基准，滑点和 shortfall 保持 --，不补 0。" type="info" :closable="false" class="page-notice" data-testid="tca-current-snapshot" />
      <div class="tca-grid">
        <div><span>策略订单 / 成单率</span><strong>{{ props.data.overview.orderCount }} / {{ formatPercent(props.data.overview.orderFillRate) }}</strong><small>FILLED {{ props.data.overview.filledOrderCount }} · CANCELLED {{ props.data.overview.cancelledOrderCount }}</small></div>
        <div><span>数量成交率</span><strong>{{ formatPercent(props.data.overview.quantityFillRate) }}</strong><small>{{ props.data.overview.filledQty }} / {{ props.data.overview.requestedQty }} 股</small></div>
        <div><span>买入计划成交率</span><strong>{{ formatPercent(props.data.overview.buyPlanFillRate) }}</strong><small>{{ props.data.overview.filledBuyQtyVsPlan }} / {{ props.data.overview.plannedBuyQty }} 股</small></div>
        <div><span>费用</span><strong><MoneyText :value="props.data.overview.feeAmount" /></strong><small>实际订单费用</small></div>
        <div><span>换手</span><strong>{{ formatMetricNumber(props.data.overview.turnoverRate, 2) }}x</strong><small>非年化 · 日均权益 <MoneyText :value="props.data.overview.averageEquity" /></small></div>
        <div><span>NEXT_OPEN 滑点</span><strong>{{ formatBps(props.data.slippage.qtyWeightedAverageSlippageBps) }}</strong><small>对照 {{ props.data.slippage.benchmark }}</small></div>
        <div><span>Implementation Shortfall</span><strong><MoneyText :value="props.data.slippage.implementationShortfallAmount" signed /></strong><small>正值为不利成本</small></div>
        <div><span>滑点覆盖率</span><strong>{{ formatPercent(props.data.slippage.coverageOfFilledStrategyOrders) }}</strong><small>{{ props.data.slippage.comparableOrderCount }} 笔可比订单</small></div>
      </div>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">按执行口径 <small>NEXT_OPEN / INTRADAY_BF / UNCLASSIFIED</small></div></template>
        <el-table :data="props.data.byPolicy" border stripe row-key="policy">
          <el-table-column prop="policy" label="执行口径" min-width="150" />
          <el-table-column prop="orderCount" label="订单" width="80" align="right" />
          <el-table-column label="成单率" width="100" align="right"><template #default="{ row }">{{ formatPercent(row.orderFillRate) }}</template></el-table-column>
          <el-table-column label="数量成交率" width="115" align="right"><template #default="{ row }">{{ formatPercent(row.quantityFillRate) }}</template></el-table-column>
          <el-table-column label="费用" width="115" align="right"><template #default="{ row }"><MoneyText :value="row.feeAmount" /></template></el-table-column>
          <el-table-column label="加权滑点" width="120" align="right"><template #default="{ row }">{{ formatBps(row.qtyWeightedAverageSlippageBps) }}</template></el-table-column>
          <el-table-column label="Shortfall" width="120" align="right"><template #default="{ row }"><MoneyText :value="row.implementationShortfallAmount" signed /></template></el-table-column>
          <el-table-column prop="benchmarkStatus" label="执行基准" min-width="180"><template #default="{ row }">{{ row.benchmarkStatus }}<span v-if="row.policy === 'INTRADAY_BF'"> · 无独立基准</span></template></el-table-column>
        </el-table>
      </el-card>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">按买卖方向</div></template>
        <el-table :data="props.data.bySide" border stripe row-key="side">
          <el-table-column prop="side" label="方向" width="90" />
          <el-table-column prop="orderCount" label="订单" width="85" align="right" />
          <el-table-column label="成单率" width="105" align="right"><template #default="{ row }">{{ formatPercent(row.orderFillRate) }}</template></el-table-column>
          <el-table-column label="数量成交率" width="120" align="right"><template #default="{ row }">{{ formatPercent(row.quantityFillRate) }}</template></el-table-column>
          <el-table-column label="买入金额" width="130" align="right"><template #default="{ row }"><MoneyText :value="row.buyAmount" /></template></el-table-column>
          <el-table-column label="卖出金额" width="130" align="right"><template #default="{ row }"><MoneyText :value="row.sellAmount" /></template></el-table-column>
          <el-table-column label="加权滑点" width="120" align="right"><template #default="{ row }">{{ formatBps(row.qtyWeightedAverageSlippageBps) }}</template></el-table-column>
          <el-table-column label="费用" width="115" align="right"><template #default="{ row }"><MoneyText :value="row.feeAmount" /></template></el-table-column>
        </el-table>
      </el-card>
      <div class="tca-detail-grid">
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">滑点与决策参考价</div></template><el-descriptions :column="1" border size="small">
          <el-descriptions-item label="滑点定义">{{ props.data.slippage.definition }}</el-descriptions-item>
          <el-descriptions-item label="决策参考口径">{{ props.data.decisionReference.basis }}</el-descriptions-item>
          <el-descriptions-item label="决策参考变动">{{ props.data.decisionReference.qtyWeightedMoveBps }} bps · {{ props.data.decisionReference.orderCount }} 笔 / {{ props.data.decisionReference.qty }} 股</el-descriptions-item>
          <el-descriptions-item label="参考价不利变动金额"><MoneyText :value="props.data.decisionReference.adverseMoveAmount" signed /></el-descriptions-item>
          <el-descriptions-item label="解释边界">{{ props.data.decisionReference.note }}；只作信息，不是执行滑点。</el-descriptions-item>
        </el-descriptions></el-card>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">未成交原因 <small>{{ props.data.unfilledReasons.length }} 类</small></div></template><el-table :data="props.data.unfilledReasons" border stripe size="small">
          <el-table-column prop="status" label="状态" width="105" />
          <el-table-column prop="reason" label="原因" min-width="150" show-overflow-tooltip />
          <el-table-column prop="policy" label="口径" min-width="155" />
          <el-table-column prop="orderCount" label="订单" width="75" align="right" />
          <el-table-column prop="unfilledQty" label="未成交数量" width="105" align="right" />
        </el-table></el-card>
      </div>
      <FeedbackWarnings :items="props.data.warnings" title="TCA 完整 warnings" />
    </template>
  </DataState>
</template>

<style scoped>
.tca-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 12px; margin-bottom: 18px; }
.tca-grid > div { display: flex; flex-direction: column; gap: 5px; padding: 13px; border: 1px solid var(--app-border); border-radius: 8px; background: #f7f9fd; }
.tca-grid span { color: var(--app-muted); font-size: 12px; }
.tca-grid strong { color: #16233c; font-size: 19px; font-variant-numeric: tabular-nums; }
.tca-grid small { color: var(--app-muted); font-size: 10px; }
.tca-detail-grid { display: grid; grid-template-columns: 1fr 1fr; gap: 18px; margin-top: 18px; }
@media (max-width: 1000px) { .tca-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } .tca-detail-grid { grid-template-columns: 1fr; } }
@media (max-width: 560px) { .tca-grid { grid-template-columns: 1fr; } }
</style>
