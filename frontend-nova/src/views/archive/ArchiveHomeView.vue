<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted } from 'vue'

import type { ArchiveWorkFact } from '@/archive/contracts'
import { buildDecisionCards, executionReason, isExecutionException, isPendingDecision, sideLabel } from '@/archive/decisionArchive'
import type { DecisionCardModel } from '@/archive/decisionArchive'
import { getDataHealthSummary, getLiveStreamJob } from '@/api/bigdata'
import { getPortfolios, getRiskAlerts } from '@/api/portfolio'
import type { RiskAlert } from '@/api/portfolio'
import { getQuantDecisions, getQuantRules } from '@/api/quant'
import { getTradeOrders } from '@/api/trade'
import type { TradeOrder } from '@/api/trade'
import ArchiveTaskCard from '@/components/archive/ArchiveTaskCard.vue'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveStatus } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatAmount, formatDateTime, formatPercent } from '@/utils/format'

const riskState = useRequest(async () => {
  const [alerts, portfolios] = await Promise.all([getRiskAlerts({ status: 'OPEN', limit: 50 }), getPortfolios()])
  return { alerts: alerts.filter((item) => item.severity === 'HIGH'), portfolios }
})
const decisionState = useRequest(async () => {
  const [decisions, rules] = await Promise.all([getQuantDecisions({ limit: 100 }), getQuantRules()])
  return { decisions, rules }
})
const orderState = useRequest(() => getTradeOrders({ page: 1, size: 100 }))
const healthState = useRequest(getDataHealthSummary)

const risks = computed(() => riskState.data.value?.alerts ?? [])
const portfolios = computed(() => riskState.data.value?.portfolios ?? [])
const decisions = computed(() => buildDecisionCards(
  (decisionState.data.value?.decisions ?? []).filter(isPendingDecision),
  decisionState.data.value?.rules ?? [],
  portfolios.value,
))
const exceptions = computed(() => (orderState.data.value?.items ?? []).filter(isExecutionException))
const actionCount = computed(() => risks.value.length + decisions.value.length + exceptions.value.length)
const loading = computed(() => riskState.loading.value || decisionState.loading.value || orderState.loading.value || healthState.loading.value)
const initialLoading = computed(() => loading.value && !riskState.data.value && !decisionState.data.value && !orderState.data.value)
const summaryReady = computed(() => Boolean(riskState.data.value && decisionState.data.value && orderState.data.value))
const liveJob = computed(() => healthState.data.value ? getLiveStreamJob(healthState.data.value) : undefined)
const failedQuality = computed(() => healthState.data.value?.quality.items.filter((item) => ['FAIL', 'FAILED'].includes(item.status)).length ?? 0)
const latestSnapshot = computed(() => healthState.data.value?.snapshots.items[0])
const latestPipeline = computed(() => healthState.data.value?.pipelines.items[0])

function portfolioFor(alert: RiskAlert) {
  return portfolios.value.find((item) => item.portfolioId === alert.portfolioId)
}

function riskTitle(alert: RiskAlert): string {
  const portfolio = portfolioFor(alert)
  const subject = alert.codeName || portfolio?.name || portfolio?.accountName || alert.accountId || '组合风险'
  return alert.codeName && alert.code ? `${subject}（${alert.code}）` : subject
}

function riskFacts(alert: RiskAlert): ArchiveWorkFact[] {
  const portfolio = portfolioFor(alert)
  return [
    { label: '组合 / 账户', value: portfolio?.name || portfolio?.accountName || alert.accountId || '组合级风险' },
    { label: '实际值 / 阈值', value: `${formatPercent(alert.metricValue)} / ${formatPercent(alert.limitValue)}` },
    { label: '风险规则', value: alert.ruleType || '未提供规则类型' },
    { label: '发生时间', value: formatDateTime(alert.createdAt) },
  ]
}

function decisionFacts(card: DecisionCardModel): ArchiveWorkFact[] {
  return [
    { label: '执行账户', value: card.accountName },
    { label: '决策预算', value: amountText(card.decision.totalBudget) },
    { label: '标的数量上限', value: card.decision.maxItems === null ? card.decision.source === 'MANUAL' ? '不适用' : '未记录（未知）' : `${card.decision.maxItems} 只` },
    { label: '数据截止', value: formatDateTime(card.decision.dataCutoff) },
  ]
}

function orderTitle(order: TradeOrder): string {
  const name = order.name || order.code || '未知标的'
  const security = order.name && order.code ? `${name}（${order.code}）` : name
  return `${security} · ${sideLabel(order.side)} ${order.qty || '--'} 股`
}

function orderFacts(order: TradeOrder): ArchiveWorkFact[] {
  return [
    { label: '执行账户', value: order.accountId },
    { label: '成交金额', value: amountText(order.filledAmount) },
    { label: '委托价格', value: amountText(order.price) },
    { label: '交易日', value: order.tradeDate || '--' },
  ]
}

function amountText(value: string | number | null | undefined): string {
  const formatted = formatAmount(value)
  return formatted === '--' ? '--' : `¥ ${formatted}`
}

function load(): void {
  void riskState.execute()
  void decisionState.execute()
  void orderState.execute()
  void healthState.execute()
}

onMounted(load)
</script>

<template>
  <ArchiveModulePage
    title="今日工作"
    kicker="ARCHIVE OS / HUMAN-FIRST COMMAND"
    description="先处理需要判断的事实，再沿档案追溯证据。风险、决策、执行与数据健康均来自当前 9000 网关的只读响应。"
  >
    <template #actions>
      <router-link class="archive-button" to="/archive/decisions">查阅决策档案 <span>→</span></router-link>
      <button class="archive-button archive-button--primary" type="button" data-testid="archive-refresh" :disabled="loading" @click="load">{{ loading ? '正在同步' : '同步真实数据' }} <span>↻</span></button>
    </template>

    <div class="archive-today" data-testid="archive-home">
      <section class="archive-focus">
        <div>
          <span class="archive-eyebrow">TODAY'S FOCUS / 只关注需要处理的事</span>
          <h2 v-if="initialLoading">正在汇总今日事实</h2>
          <h2 v-else-if="summaryReady && actionCount > 0"><strong>{{ actionCount }}</strong> 项事实等待你的判断</h2>
          <h2 v-else-if="summaryReady">当前没有待处理事项。</h2>
          <h2 v-else>部分工作数据需要重新读取</h2>
          <p v-if="summaryReady">{{ actionCount > 0 ? '按风险、决策与执行顺序核对原因和证据，再进入对应档案工作区。' : '当前查询范围内没有未处置高优风险、待处理决策或执行异常。' }}</p>
          <p v-else>各工作区保留独立错误与重试状态，已读取的数据仍可继续查阅。</p>
        </div>
        <div class="archive-focus__date"><strong>{{ dayjs().format('YYYY.MM.DD') }}</strong><span>{{ dayjs().format('dddd') }} / READ ONLY</span></div>
      </section>

      <ArchiveMetricGrid>
        <ArchiveMetric label="未处置高优风险" code="RISK" :value="riskState.data.value ? risks.length : '--'" :tone="risks.length ? 'danger' : 'neutral'" hint="OPEN · HIGH · 最多 50 条" />
        <ArchiveMetric label="待处理决策" code="DECISION" :value="decisionState.data.value ? decisions.length : '--'" :tone="decisions.length ? 'warning' : 'neutral'" hint="DRAFT / CONFIRMED · 最多 100 条" />
        <ArchiveMetric label="执行异常" code="ORDER" :value="orderState.data.value ? exceptions.length : '--'" :tone="exceptions.length ? 'danger' : 'neutral'" hint="最近 100 笔委托中的异常" />
        <ArchiveMetric label="实时数据状态" code="HEALTH" :value="liveJob ? (liveJob.stale ? '心跳过期' : liveJob.status === 'RUNNING' ? '运行中' : liveJob.status) : healthState.data.value ? '无实时作业' : '--'" :tone="liveJob?.stale ? 'danger' : liveJob ? 'success' : 'neutral'" :hint="liveJob ? `最近心跳 ${formatDateTime(liveJob.heartbeatAt)}` : '流处理与质量状态见下方摘要'" />
      </ArchiveMetricGrid>

      <section class="archive-panel" aria-labelledby="archive-risk-heading">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">01 / RISK & CAUSE</span><h2 id="archive-risk-heading">今日高优风险</h2><p>先看标的、账户和风险原因，再核对实际值与阈值。</p></div><router-link class="archive-button" to="/archive/module/trade-portfolios">组合与风控 →</router-link></header>
        <div class="archive-panel__body">
          <ArchiveDataState :loading="riskState.loading.value && !riskState.data.value" :error="riskState.error.value" :empty="!riskState.loading.value && !riskState.error.value && risks.length === 0" empty-text="当前没有未处置高优风险" @retry="riskState.execute">
            <div class="archive-task-grid" data-testid="archive-risk-list">
              <ArchiveTaskCard v-for="alert in risks" :key="alert.alertId" :title="riskTitle(alert)" :eyebrow="alert.ruleType || 'PORTFOLIO RISK'" :status="alert.severity" :summary="alert.message || '未提供风险说明，请进入组合与风控核对。'" :facts="riskFacts(alert)" :technical-id="alert.alertId" technical-label="告警 ID" to="/archive/module/trade-portfolios" action-label="核对组合风险" />
            </div>
          </ArchiveDataState>
        </div>
      </section>

      <section class="archive-panel" aria-labelledby="archive-decision-heading">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / DECISION QUEUE</span><h2 id="archive-decision-heading">待处理决策</h2><p>用规则名称、日期、账户和预算定位工作，不再从长编号开始。</p></div><router-link class="archive-button" to="/archive/decisions">全部决策档案 →</router-link></header>
        <div class="archive-panel__body">
          <ArchiveDataState :loading="decisionState.loading.value && !decisionState.data.value" :error="decisionState.error.value" :empty="!decisionState.loading.value && !decisionState.error.value && decisions.length === 0" empty-text="当前没有待确认或待执行决策" @retry="decisionState.execute">
            <div class="archive-task-grid" data-testid="archive-decision-list">
              <ArchiveTaskCard v-for="card in decisions" :key="card.decision.decisionId" :title="card.title" eyebrow="QUANT DECISION" :status="card.decision.status" :summary="card.decision.note || `${card.ruleName} 的买前决策，等待人工核对证据。`" :facts="decisionFacts(card)" :technical-id="card.decision.decisionId" technical-label="决策 ID" :to="`/archive/decisions?decisionId=${encodeURIComponent(card.decision.decisionId)}`" action-label="阅读决策证据" />
            </div>
          </ArchiveDataState>
        </div>
      </section>

      <section class="archive-panel" aria-labelledby="archive-order-heading">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">03 / EXECUTION EXCEPTION</span><h2 id="archive-order-heading">执行异常</h2><p>按标的、方向、数量与异常原因定位最近委托。</p></div><router-link class="archive-button" to="/archive/module/trade-orders">委托与执行管理 →</router-link></header>
        <div class="archive-panel__body">
          <ArchiveDataState :loading="orderState.loading.value && !orderState.data.value" :error="orderState.error.value" :empty="!orderState.loading.value && !orderState.error.value && exceptions.length === 0" empty-text="最近 100 笔委托中没有执行异常" @retry="orderState.execute">
            <div class="archive-task-grid" data-testid="archive-exception-list">
              <ArchiveTaskCard v-for="order in exceptions" :key="order.orderId" :title="orderTitle(order)" eyebrow="ORDER EXCEPTION" :status="order.status" :summary="executionReason(order)" :facts="orderFacts(order)" :technical-id="order.orderId" technical-label="委托 ID" to="/archive/module/trade-orders" action-label="查看执行档案" />
            </div>
          </ArchiveDataState>
        </div>
      </section>

      <section class="archive-panel" aria-labelledby="archive-health-heading">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">04 / DATA HEALTH</span><h2 id="archive-health-heading">数据健康摘要</h2><p>平台数据事实与业务风险分开阅读，异常需进入运行档案核对。</p></div><router-link class="archive-button" to="/archive/module/realtime-bigdata">数据底座运行状态 →</router-link></header>
        <div class="archive-panel__body">
          <ArchiveDataState :loading="healthState.loading.value && !healthState.data.value" :error="healthState.error.value" @retry="healthState.execute">
            <template v-if="healthState.data.value">
              <ArchiveMetricGrid :columns="5">
                <ArchiveMetric label="实时流处理" code="STREAM" :tone="liveJob?.stale ? 'danger' : 'neutral'"><ArchiveStatus :status="liveJob?.stale ? 'STALE' : liveJob?.status || 'EMPTY'" /></ArchiveMetric>
                <ArchiveMetric label="待处理死信" code="OPEN DLQ" :value="healthState.data.value.dlq.total" :tone="healthState.data.value.dlq.total ? 'danger' : 'success'" hint="平台数据健康事实" />
                <ArchiveMetric label="质量未通过" code="QUALITY" :value="failedQuality" :tone="failedQuality ? 'danger' : 'success'" :hint="`当前返回 ${healthState.data.value.quality.items.length} 条质量结果`" />
                <ArchiveMetric label="最新数据快照" code="SNAPSHOT" :hint="latestSnapshot ? `${latestSnapshot.snapshotType} · ${latestSnapshot.targetDate}` : '暂无快照'"><ArchiveStatus :status="latestSnapshot?.status || 'EMPTY'" /></ArchiveMetric>
                <ArchiveMetric label="最近数据管道" code="PIPELINE" :hint="latestPipeline ? `${latestPipeline.stage} · ${latestPipeline.tradeDate}` : '暂无运行'"><ArchiveStatus :status="latestPipeline?.status || 'EMPTY'" /></ArchiveMetric>
              </ArchiveMetricGrid>
            </template>
          </ArchiveDataState>
        </div>
      </section>
    </div>
  </ArchiveModulePage>
</template>

<style scoped>
.archive-today { display: flex; flex-direction: column; gap: 22px; }
.archive-focus { display: flex; align-items: flex-end; justify-content: space-between; min-height: 188px; padding: 28px 30px; background: linear-gradient(110deg, rgba(165,111,53,.09), transparent 62%); border: 1px solid var(--archive-line); gap: 28px; }
.archive-focus h2 { margin: 17px 0 11px; font-size: clamp(25px, 3vw, 38px); font-weight: 400; letter-spacing: -.045em; }
.archive-focus h2 strong { margin-right: 9px; color: var(--archive-accent); font-family: var(--archive-mono); font-size: 1.25em; font-weight: 400; }
.archive-focus p { max-width: 700px; margin: 0; color: var(--archive-muted); font-size: 11px; line-height: 1.8; }
.archive-focus__date { display: flex; align-items: flex-end; flex-direction: column; flex: 0 0 auto; }
.archive-focus__date strong { font-family: var(--archive-mono); font-size: 20px; font-weight: 400; }
.archive-focus__date span { margin-top: 7px; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.archive-task-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.archive-panel__body > .archive-data-state { border: 0; }
@media (max-width: 1180px) { .archive-task-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 720px) { .archive-focus { align-items: flex-start; flex-direction: column; padding: 24px 20px; } .archive-focus__date { align-items: flex-start; } .archive-task-grid { grid-template-columns: 1fr; } }
</style>
