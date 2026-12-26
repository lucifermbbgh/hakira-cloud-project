<script setup lang="ts">
import type { QuantDecisionReview } from '@/api/quant'
import MetricCard from '@/components/common/MetricCard.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatDateTime, formatPercent } from '@/utils/format'

defineProps<{ review: QuantDecisionReview | null; decisionStatus: string }>()
</script>

<template>
  <div v-if="!review" class="data-state" data-testid="review-empty">
    <span class="data-state__icon">∅</span>
    <span class="data-state__title">尚未生成复盘</span>
    <span class="data-state__detail">当前决策状态为 {{ decisionStatus }}。只有真实存在的 review 才会在此展示，无关联委托不会显示为可复盘。</span>
  </div>
  <div v-else class="review-report" data-testid="review-report">
    <div class="review-heading"><div><span class="kicker">REVIEW REPORT / CLOSED LOOP</span><h2>决策复盘报告</h2></div><div><StatusTag :status="review.win ? 'PASS' : 'FAIL'" /><span class="entry-id">{{ review.reviewId }}</span></div></div>
    <div class="metric-grid">
      <MetricCard label="NET PNL" code="净盈亏"><MoneyText :value="review.netPnl" signed /></MetricCard>
      <MetricCard label="NET RETURN" code="净收益" :value="formatPercent(review.netReturn)" />
      <MetricCard label="BENCHMARK" code="基准" :value="formatPercent(review.benchmarkReturn)" />
      <MetricCard label="EXCESS RETURN" code="超额" :value="formatPercent(review.excessReturn)" />
    </div>
    <el-descriptions :column="4" border class="review-descriptions">
      <el-descriptions-item label="买入金额"><MoneyText :value="review.buyAmount" /></el-descriptions-item>
      <el-descriptions-item label="卖出金额"><MoneyText :value="review.sellAmount" /></el-descriptions-item>
      <el-descriptions-item label="费用"><MoneyText :value="review.fees" /></el-descriptions-item>
      <el-descriptions-item label="毛盈亏"><MoneyText :value="review.grossPnl" signed /></el-descriptions-item>
      <el-descriptions-item label="MAE">{{ formatPercent(review.mae) }}</el-descriptions-item>
      <el-descriptions-item label="MFE">{{ formatPercent(review.mfe) }}</el-descriptions-item>
      <el-descriptions-item label="开盘缺口">{{ formatPercent(review.openGapPct) }}</el-descriptions-item>
      <el-descriptions-item label="复盘日">{{ review.reviewDate }}</el-descriptions-item>
      <el-descriptions-item label="退出原因">{{ review.exitReason }}</el-descriptions-item>
      <el-descriptions-item label="后续观点">{{ review.followUp }}</el-descriptions-item>
      <el-descriptions-item label="委托 / 成交">{{ review.orderCount }} / {{ review.fillCount }}</el-descriptions-item>
      <el-descriptions-item label="创建时间">{{ formatDateTime(review.createdAt) }}</el-descriptions-item>
      <el-descriptions-item label="说明" :span="4">{{ review.followUpNote || '--' }}</el-descriptions-item>
    </el-descriptions>
    <h3>逐股复盘明细 <span>{{ review.items.length }} RECORDS</span></h3>
    <el-table :data="review.items">
      <el-table-column label="标的" min-width="140"><template #default="{ row }"><strong>{{ row.name }}</strong><div class="entry-id">{{ row.code }}</div></template></el-table-column>
      <el-table-column label="买 / 卖数量" width="120" align="right"><template #default="{ row }">{{ row.buyQty }} / {{ row.sellQty }}</template></el-table-column>
      <el-table-column label="买 / 卖均价" width="140" align="right"><template #default="{ row }">{{ row.buyAvgPrice }} / {{ row.sellAvgPrice }}</template></el-table-column>
      <el-table-column label="买入 / 卖出金额" min-width="160" align="right"><template #default="{ row }"><MoneyText :value="row.buyAmount" /> / <MoneyText :value="row.sellAmount" /></template></el-table-column>
      <el-table-column label="费用" min-width="120" align="right"><template #default="{ row }"><MoneyText :value="row.buyFees + row.sellFees" /></template></el-table-column>
      <el-table-column label="净盈亏" min-width="115" align="right"><template #default="{ row }"><MoneyText :value="row.netPnl" signed /></template></el-table-column>
      <el-table-column label="净收益" width="100" align="right"><template #default="{ row }">{{ formatPercent(row.netReturn) }}</template></el-table-column>
      <el-table-column label="MAE / MFE" width="130" align="right"><template #default="{ row }">{{ formatPercent(row.mae) }} / {{ formatPercent(row.mfe) }}</template></el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.review-report { display: flex; flex-direction: column; gap: 20px; }
.review-heading { display: flex; align-items: flex-end; justify-content: space-between; }
.review-heading h2 { margin: 8px 0 0; font-size: 24px; font-weight: 400; }
.review-heading > div:last-child { display: flex; align-items: flex-end; flex-direction: column; gap: 8px; }
.review-descriptions { margin-top: 2px; }
h3 { margin: 4px 0 0; color: var(--text-primary); font-size: 14px; font-weight: 500; }
h3 span { margin-left: 8px; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
strong { display: block; margin-bottom: 4px; color: var(--text-primary); font-weight: 500; }
</style>
