<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'

import { getQuantDecisions, getQuantDecisionStats } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import MetricCard from '@/components/common/MetricCard.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatPercent } from '@/utils/format'

const router = useRouter()
const accountId = ref('')
const status = ref('')
const date = ref('')
const state = useRequest(async () => {
  const [decisions, stats] = await Promise.all([
    getQuantDecisions({ accountId: accountId.value || undefined, date: date.value || undefined, status: status.value || undefined, limit: 100 }),
    getQuantDecisionStats({ accountId: accountId.value || undefined }),
  ])
  return { decisions, stats }
})
function reset(): void {
  accountId.value = ''
  status.value = ''
  date.value = ''
  void state.execute()
}
function openDecision(decisionId: string): void { void router.push(`/quant/decisions/${decisionId}`) }
onMounted(state.execute)
</script>

<template>
  <div class="page-stack">
    <PageHeader kicker="DECISION / REVIEW ARCHIVE" title="决策与复盘" description="从真实运行生成决策，再沿委托、成交与复盘检查闭环。点击任意决策进入 Decision 360。">
      <span class="status-tag">LIMIT 100 / REAL DATA</span>
    </PageHeader>
    <DataState :loading="state.loading.value && !state.data.value" :error="state.error.value" @retry="state.execute">
      <template v-if="state.data.value">
        <div class="metric-grid decision-stats" data-testid="decision-stats">
          <MetricCard label="DECISIONS / REVIEWED" code="样本" :value="`${state.data.value.stats.decisions} / ${state.data.value.stats.reviewed}`" hint="决策 / 已复盘" />
          <MetricCard label="WIN RATE" code="胜率" :value="formatPercent(state.data.value.stats.winRate)" hint="已复盘样本" />
          <MetricCard label="CUMULATIVE NET PNL" code="净盈亏"><MoneyText :value="state.data.value.stats.cumulativeNetPnl" signed /></MetricCard>
          <MetricCard label="CUMULATIVE FEES" code="费用"><MoneyText :value="state.data.value.stats.cumulativeFees" /></MetricCard>
          <MetricCard label="AVG NET RETURN" code="净收益" :value="formatPercent(state.data.value.stats.avgNetReturn)" />
          <MetricCard label="AVG EXCESS RETURN" code="超额" :value="formatPercent(state.data.value.stats.avgExcessReturn)" />
          <MetricCard label="PROFIT FACTOR" code="PF" :value="state.data.value.stats.profitFactor?.toFixed(2) ?? '--'" />
          <MetricCard label="MAX DRAWDOWN" code="回撤" :value="formatPercent(state.data.value.stats.maxDrawdownPct)" />
        </div>
        <form class="filter-bar" @submit.prevent="state.execute">
          <label class="filter-field"><span>ACCOUNT / 账户</span><el-input v-model="accountId" clearable placeholder="全部账户" style="width: 170px" /></label>
          <label class="filter-field"><span>STATUS / 状态</span><el-select v-model="status" clearable placeholder="全部状态" style="width: 160px"><el-option v-for="item in ['DRAFT','CONFIRMED','CLOSED','CANCELLED']" :key="item" :label="item" :value="item" /></el-select></label>
          <label class="filter-field"><span>DECISION DATE / 决策日</span><el-date-picker v-model="date" value-format="YYYY-MM-DD" clearable style="width: 160px" /></label>
          <el-button native-type="submit" type="primary">查询真实数据</el-button>
          <el-button @click="reset">重置</el-button>
        </form>
        <NovaPanel index="01" title="决策档案" :subtitle="`${state.data.value.decisions.length} RECORDS / 限量查询不分页`" flush>
          <DataState :loading="state.loading.value" :empty="state.data.value.decisions.length === 0" empty-text="当前筛选条件下没有决策">
            <el-table :data="state.data.value.decisions" data-testid="decision-table" @row-click="(row: { decisionId: string }) => openDecision(row.decisionId)">
              <el-table-column label="决策 ID" min-width="245"><template #default="{ row }"><button class="decision-link entry-id" data-testid="decision-link" @click.stop="openDecision(row.decisionId)">{{ row.decisionId }}</button></template></el-table-column>
              <el-table-column prop="decisionDate" label="决策日" width="110" />
              <el-table-column label="规则 / 版本" min-width="190"><template #default="{ row }"><span>{{ row.ruleId }}</span><div class="cell-subtitle">VERSION {{ row.ruleVersion }}</div></template></el-table-column>
              <el-table-column prop="accountId" label="账户" min-width="135" />
              <el-table-column label="预算" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.totalBudget" /></template></el-table-column>
              <el-table-column label="状态" width="125"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
              <el-table-column label="数据截止" min-width="170"><template #default="{ row }">{{ formatDateTime(row.dataCutoff) }}</template></el-table-column>
              <el-table-column label="360" width="70" align="center"><template #default><span class="open-arrow">↗</span></template></el-table-column>
            </el-table>
          </DataState>
        </NovaPanel>
        <div class="notice">决策与交易的关联口径为 trade_order.strategy = decisionId。复盘是历史事实汇总，不构成策略有效性或未来收益承诺。</div>
      </template>
    </DataState>
  </div>
</template>

<style scoped>
.decision-stats { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.decision-stats :deep(.metric-card) { min-height: 110px; }
.decision-stats :deep(.metric-value) { font-size: 24px; }
.decision-link { padding: 0; background: transparent; border: 0; cursor: pointer; text-align: left; }
.decision-link:hover { text-decoration: underline; }
.cell-subtitle { margin-top: 4px; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.open-arrow { color: var(--accent-primary); font-size: 16px; }
@media (max-width: 1100px) { .decision-stats { grid-template-columns: repeat(2, 1fr); } }
</style>
