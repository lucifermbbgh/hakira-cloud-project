<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted } from 'vue'

import { getDataHealthSummary, getLiveStreamJob } from '@/api/bigdata'
import { getRiskAlerts, getPortfolios } from '@/api/portfolio'
import { getQuantDecisions } from '@/api/quant'
import { getTradeOrders } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import MetricCard from '@/components/common/MetricCard.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import DataHealthPanel from '@/components/today/DataHealthPanel.vue'
import DecisionQueue from '@/components/today/DecisionQueue.vue'
import RiskList from '@/components/today/RiskList.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/format'

const riskState = useRequest(async () => {
  const [alerts, portfolios] = await Promise.all([getRiskAlerts({ status: 'OPEN', limit: 50 }), getPortfolios()])
  return { alerts: alerts.filter((item) => item.severity === 'HIGH'), portfolios }
})
const decisionState = useRequest(() => getQuantDecisions({ limit: 100 }))
const orderState = useRequest(() => getTradeOrders({ page: 1, size: 100 }))
const healthState = useRequest(getDataHealthSummary)
const risks = computed(() => riskState.data.value?.alerts ?? [])
const decisions = computed(() => (decisionState.data.value ?? []).filter((item) => ['DRAFT', 'CONFIRMED'].includes(item.status)))
const exceptions = computed(() => (orderState.data.value?.items ?? []).filter((item) => ['REJECTED', 'EXPIRED', 'PARTIALLY_FILLED'].includes(item.status)))
const actionCount = computed(() => risks.value.length + decisions.value.length + exceptions.value.length)
const streamJob = computed(() => healthState.data.value ? getLiveStreamJob(healthState.data.value) : undefined)
function load(): void {
  void riskState.execute()
  void decisionState.execute()
  void orderState.execute()
  void healthState.execute()
}
onMounted(load)
</script>

<template>
  <div class="page-stack today-page">
    <PageHeader kicker="COMMAND DECK / TODAY" title="今日决策台" description="将真实风险、待处理决策、执行闭环与数据健康收束到同一个判断界面。所有事实来自当前 dev 网关。">
      <div class="date-block"><strong>{{ dayjs().format('YYYY.MM.DD') }}</strong><span>{{ dayjs().format('dddd') }} / LIVE WORKSPACE</span></div>
      <el-button plain :loading="riskState.loading.value || healthState.loading.value" data-testid="today-refresh" @click="load">同步数据</el-button>
    </PageHeader>

    <section class="command-hero nova-panel scan-line nova-enter nova-enter-delay">
      <div class="command-hero__copy">
        <div class="kicker">TODAY'S FOCUS / 只关注需要判断的事</div>
        <h2 v-if="actionCount > 0"><span>{{ actionCount }}</span> 项事实等待你的判断</h2>
        <h2 v-else>今天无需行动<span class="hero-period">。</span></h2>
        <p>{{ actionCount > 0 ? '先核对证据与数据截至时间，再进入对应工作区。NOVA 不代替人执行任何业务后果。' : '当前查询范围内没有高优风险、待处理决策或执行异常。' }}</p>
        <div class="hero-actions"><el-button type="primary" @click="$router.push('/quant/research/decisions')">复核决策</el-button><el-button plain @click="$router.push('/quant/research/runs')">查看研究运行</el-button></div>
      </div>
      <div class="command-radar" aria-hidden="true"><div class="radar-ring radar-ring--outer" /><div class="radar-ring radar-ring--inner" /><div class="radar-axis radar-axis--x" /><div class="radar-axis radar-axis--y" /><div class="radar-core"><strong>{{ actionCount.toString().padStart(2, '0') }}</strong><span>ACTION</span></div><i class="radar-point radar-point--a" /><i class="radar-point radar-point--b" /><i class="radar-point radar-point--c" /></div>
      <div class="command-hero__status"><span><i class="live-dot" /> REAL API</span><span>READ ONLY</span><span>DATA AGE VISIBLE</span></div>
    </section>

    <div class="metric-grid">
      <MetricCard label="OPEN HIGH RISK" code="RISK" :value="risks.length" hint="未处置高优组合风险" />
      <MetricCard label="DECISION QUEUE" code="DECISION" :value="decisions.length" hint="DRAFT / CONFIRMED" />
      <MetricCard label="EXECUTION EXCEPTION" code="ORDER" :value="exceptions.length" hint="最近 100 笔委托中的异常" />
      <MetricCard label="STREAM STATUS" code="B0" :value="streamJob?.stale ? 'STALE' : streamJob?.status || (healthState.data.value ? 'NO LIVE' : '--')" :hint="streamJob ? `LIVE · Checkpoint ${streamJob.checkpointNo} · ${formatDateTime(streamJob.heartbeatAt)}` : healthState.data.value ? '未找到 LIVE attempt，请查看运行账本' : '正在读取流作业'" />
    </div>

    <section class="intent-grid">
      <button class="intent-card" @click="$router.push('/quant/research/catalog')"><span class="intent-card__index">01 / RESEARCH</span><strong>验证一个想法</strong><small>从真实行业、指标与运行结果开始 →</small></button>
      <a class="intent-card" href="#risk-section"><span class="intent-card__index">02 / RISK</span><strong>核对持仓风险</strong><small>查看高优风险的原因、实际值与阈值 →</small></a>
      <button class="intent-card" @click="$router.push('/quant/research/decisions')"><span class="intent-card__index">03 / TRACE</span><strong>追溯一笔决策</strong><small>进入 Decision 360 查看完整证据链 →</small></button>
    </section>

    <div id="risk-section" class="today-grid">
      <NovaPanel index="01" title="未处置高优风险" subtitle="OPEN / HIGH" flush>
        <template #extra><span class="panel-count">{{ risks.length }}</span></template>
        <DataState :loading="riskState.loading.value && !riskState.data.value" :error="riskState.error.value" :empty="!riskState.loading.value && !riskState.error.value && risks.length === 0" empty-text="今天没有未处置高优风险" @retry="riskState.execute">
          <RiskList :alerts="risks" :portfolios="riskState.data.value?.portfolios ?? []" />
        </DataState>
      </NovaPanel>
      <NovaPanel index="02" title="待处理决策" subtitle="LIMIT 100 / NO PAGINATION">
        <template #extra><el-button link type="primary" @click="$router.push('/quant/research/decisions')">全部决策 →</el-button></template>
        <DataState :loading="decisionState.loading.value && !decisionState.data.value" :error="decisionState.error.value" :empty="!decisionState.loading.value && !decisionState.error.value && decisions.length === 0" empty-text="当前没有待确认或待执行决策" @retry="decisionState.execute">
          <DecisionQueue :decisions="decisions" />
        </DataState>
      </NovaPanel>
    </div>

    <NovaPanel index="03" title="执行与闭环异常" subtitle="REJECTED / EXPIRED / PARTIALLY FILLED" flush>
      <template #extra><span class="panel-subtitle">SOURCE /trade/orders · PAGE 1 · SIZE 100</span></template>
      <DataState :loading="orderState.loading.value && !orderState.data.value" :error="orderState.error.value" :empty="!orderState.loading.value && !orderState.error.value && exceptions.length === 0" empty-text="最近委托中没有执行异常" @retry="orderState.execute">
        <el-table :data="exceptions" data-testid="order-exceptions">
          <el-table-column label="委托 ID" min-width="230"><template #default="{ row }"><span class="entry-id">{{ row.orderId }}</span></template></el-table-column>
          <el-table-column label="账户 / 标的" min-width="160"><template #default="{ row }">{{ row.accountId }}<div class="cell-subtitle">{{ row.name }} {{ row.code }}</div></template></el-table-column>
          <el-table-column label="方向 / 数量" width="130"><template #default="{ row }">{{ row.side }} · {{ row.qty || '--' }}</template></el-table-column>
          <el-table-column label="状态" width="150"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column prop="rejectReason" label="原因" min-width="200"><template #default="{ row }">{{ row.rejectReason || '未提供原因，请查看原始委托' }}</template></el-table-column>
          <el-table-column prop="tradeDate" label="交易日" width="110" />
        </el-table>
      </DataState>
    </NovaPanel>

    <NovaPanel index="04" title="数据健康与运行证据" subtitle="B0 READ-ONLY LEDGER" flush>
      <template #extra><span class="panel-subtitle">真实平台状态 · 非业务告警</span></template>
      <DataState :loading="healthState.loading.value && !healthState.data.value" :error="healthState.error.value" :empty="!healthState.loading.value && !healthState.error.value && !healthState.data.value" @retry="healthState.execute">
        <DataHealthPanel v-if="healthState.data.value" :summary="healthState.data.value" />
      </DataState>
    </NovaPanel>
  </div>
</template>

<style scoped>
.date-block { display: flex; align-items: flex-end; flex-direction: column; }
.date-block strong { color: var(--text-secondary); font-family: var(--font-mono); font-size: 16px; font-weight: 400; letter-spacing: .04em; }
.date-block span { margin-top: 5px; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
.command-hero { min-height: 288px; padding: 38px 40px 28px; background: linear-gradient(110deg, rgba(var(--accent-primary-rgb), .075), transparent 48%), var(--surface-panel); }
.command-hero__copy { position: relative; z-index: 2; max-width: 660px; }
.command-hero h2 { margin: 16px 0 12px; font-size: clamp(26px, 3vw, 40px); font-weight: 300; letter-spacing: -.045em; }
.command-hero h2 > span:first-child { margin-right: 8px; color: var(--accent-primary); font-family: var(--font-mono); font-size: 1.28em; text-shadow: 0 0 28px rgba(var(--accent-primary-rgb), .18); }
.hero-period { color: var(--accent-primary); }
.command-hero__copy > p { max-width: 580px; margin: 0; color: var(--text-secondary); font-size: 12px; line-height: 1.8; }
.hero-actions { display: flex; margin-top: 26px; gap: 10px; }
.command-hero__status { position: absolute; right: 30px; bottom: 20px; left: 40px; display: flex; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; gap: 24px; }
.command-hero__status span { display: flex; align-items: center; gap: 7px; }
.command-radar { position: absolute; top: 16px; right: 4%; width: 260px; height: 230px; opacity: .8; }
.radar-ring { position: absolute; border: 1px solid var(--border-strong); border-radius: 50%; }
.radar-ring--outer { inset: 10px 25px; }
.radar-ring--outer::before, .radar-ring--outer::after { position: absolute; inset: 18px; content: ""; border: 1px dashed var(--border-subtle); border-radius: 50%; }
.radar-ring--outer::after { inset: 42px; border-style: solid; }
.radar-ring--inner { inset: 74px 89px; background: rgba(var(--accent-primary-rgb), .05); box-shadow: 0 0 45px rgba(var(--accent-primary-rgb), .1); }
.radar-axis { position: absolute; background: var(--border-subtle); }
.radar-axis--x { top: 50%; right: 25px; left: 25px; height: 1px; }
.radar-axis--y { top: 10px; bottom: 10px; left: 50%; width: 1px; }
.radar-core { position: absolute; inset: 74px 89px; z-index: 2; display: flex; align-items: center; justify-content: center; flex-direction: column; }
.radar-core strong { color: var(--accent-primary); font-family: var(--font-mono); font-size: 28px; font-weight: 400; }
.radar-core span { color: var(--text-muted); font-family: var(--font-mono); font-size: 7px; letter-spacing: .14em; }
.radar-point { position: absolute; width: 6px; height: 6px; background: var(--accent-primary); border-radius: 50%; box-shadow: 0 0 12px var(--accent-primary); }
.radar-point--a { top: 44px; left: 75px; }
.radar-point--b { right: 48px; bottom: 62px; background: var(--warning); }
.radar-point--c { bottom: 27px; left: 106px; width: 4px; height: 4px; }
.intent-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 14px; }
.intent-card { display: flex; align-items: flex-start; flex-direction: column; min-height: 116px; padding: 20px; color: var(--text-secondary); text-align: left; background: linear-gradient(120deg, var(--surface-glass), transparent); border: 1px solid var(--border-subtle); border-radius: 9px; cursor: pointer; transition: all var(--duration-fast); gap: 9px; }
.intent-card:hover { border-color: var(--border-strong); transform: translateY(-2px); }
.intent-card__index { color: var(--accent-primary); font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; }
.intent-card strong { color: var(--text-primary); font-size: 14px; font-weight: 500; }
.intent-card small { color: var(--text-muted); font-size: 10px; }
.today-grid { display: grid; grid-template-columns: minmax(0, 1.15fr) minmax(360px, .85fr); gap: 20px; }
.panel-count { display: grid; min-width: 26px; height: 26px; place-items: center; color: var(--danger); background: rgba(var(--danger-rgb), .07); border: 1px solid rgba(var(--danger-rgb), .2); border-radius: 50%; font-family: var(--font-mono); font-size: 10px; }
.cell-subtitle { margin-top: 4px; color: var(--text-muted); font-size: 9px; }
@media (max-width: 1250px) { .today-grid { grid-template-columns: 1fr; } .command-radar { right: 0; opacity: .45; } }
@media (max-width: 760px) { .command-hero { padding: 28px 22px 54px; } .command-radar { display: none; } .command-hero__status { left: 22px; gap: 12px; } .intent-grid { grid-template-columns: 1fr; } }
</style>
