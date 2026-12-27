<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { ArchiveDetailItem, ArchiveRecordColumn } from '@/archive/contracts'
import { buildDecisionCards, isPendingDecision, sideLabel } from '@/archive/decisionArchive'
import { getDecisionEvidence } from '@/api/decision360'
import { getPortfolios } from '@/api/portfolio'
import { getQuantDecisions, getQuantRules } from '@/api/quant'
import type { QuantDecisionItem } from '@/api/quant'
import type { TradeFill } from '@/api/trade'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatAmount, formatDateTime, formatNumber, formatPercent } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const state = useRequest(async () => {
  const [decisions, rules, portfolios] = await Promise.all([
    getQuantDecisions({ limit: 100 }),
    getQuantRules(),
    getPortfolios(),
  ])
  return { decisions, rules, portfolios }
})
const evidenceState = useRequest(getDecisionEvidence)
const selectedDecisionId = ref('')
const query = ref('')
const status = ref('')

const cards = computed(() => buildDecisionCards(
  state.data.value?.decisions ?? [],
  state.data.value?.rules ?? [],
  state.data.value?.portfolios ?? [],
))
const filteredCards = computed(() => {
  const keyword = query.value.trim().toLocaleLowerCase()
  return cards.value.filter((card) => {
    if (status.value && card.decision.status !== status.value) return false
    if (!keyword) return true
    return [card.title, card.ruleName, card.accountName, card.decision.decisionDate, card.decision.decisionId]
      .some((value) => value.toLocaleLowerCase().includes(keyword))
  })
})
const selectedCard = computed(() => cards.value.find((card) => card.decision.decisionId === selectedDecisionId.value))
const pendingCount = computed(() => cards.value.filter((card) => isPendingDecision(card.decision)).length)
const closedCount = computed(() => cards.value.filter((card) => card.decision.status === 'CLOSED').length)
const evidence = computed(() => evidenceState.data.value)
const currentTitle = computed(() => {
  const decision = evidence.value?.detail.decision ?? selectedCard.value?.decision
  if (!decision) return '选择一份决策档案'
  const subject = decision.source === 'MANUAL'
    ? '手工决策'
    : evidence.value?.rule?.ruleName || selectedCard.value?.ruleName || '规则未记录'
  return `${subject} · ${decision.decisionDate}`
})
const fills = computed(() => evidence.value?.orders.flatMap((order) => order.fills.map((fill) => ({
  ...fill,
  name: fill.name || order.name,
  orderName: order.name,
}))) ?? [])

const decisionItemColumns: ArchiveRecordColumn<QuantDecisionItem>[] = [
  { key: 'name', label: '标的', value: (item) => `${item.name || '未知标的'}（${item.code}）` },
  { key: 'side', label: '方向', value: () => '买入' },
  { key: 'plannedQty', label: '计划数量', align: 'right', value: (item) => `${formatNumber(item.plannedQty, 0)} 股` },
  { key: 'referencePrice', label: '参考价格', align: 'right', value: (item) => amountText(item.referencePrice) },
  { key: 'estimatedAmount', label: '预计金额', align: 'right', value: (item) => amountText(item.estimatedAmount) },
  { key: 'score', label: '评分', align: 'right', value: (item) => formatNumber(item.score) },
]

type EvidenceFill = TradeFill & { orderName: string }
const fillColumns: ArchiveRecordColumn<EvidenceFill>[] = [
  { key: 'name', label: '标的', value: (fill) => `${fill.name || fill.orderName || '未知标的'}（${fill.code}）` },
  { key: 'side', label: '方向', value: (fill) => sideLabel(fill.side) },
  { key: 'qty', label: '成交数量', align: 'right', value: (fill) => `${formatAmount(fill.qty)} 股` },
  { key: 'price', label: '成交价格', align: 'right', value: (fill) => amountText(fill.price) },
  { key: 'amount', label: '成交金额', align: 'right', value: (fill) => amountText(fill.amount) },
  { key: 'tradeTime', label: '成交时间', value: (fill) => formatDateTime(fill.tradeTime || fill.tradeDate) },
]

const decisionDetails = computed<ArchiveDetailItem[]>(() => {
  const decision = evidence.value?.detail.decision ?? selectedCard.value?.decision
  if (!decision) return []
  const manual = decision.source === 'MANUAL'
  return [
    { label: '决策来源', value: manual ? '手工决策' : '规则决策' },
    { label: '执行账户', value: selectedCard.value?.accountName || decision.accountId },
    { label: '决策预算', value: amountText(decision.totalBudget) },
    { label: '规则版本', value: manual ? '不适用' : decision.ruleVersion === null ? '未记录（未知）' : `v${decision.ruleVersion}` },
    { label: '标的数量上限', value: decision.maxItems === null ? manual ? '不适用' : '未记录（未知）' : `${decision.maxItems} 只` },
    { label: '数据截止', value: formatDateTime(decision.dataCutoff) },
    { label: '最近更新', value: formatDateTime(decision.updatedAt) },
    { label: '决策 ID', value: decision.decisionId, copy: true },
    { label: '规则 ID', value: decision.ruleId || (manual ? '不适用' : '未记录（未知）'), copy: Boolean(decision.ruleId) },
    { label: '运行 ID', value: decision.runId || (manual ? '不适用' : '未记录（未知）'), copy: Boolean(decision.runId) },
  ]
})

const reviewDetails = computed<ArchiveDetailItem[]>(() => {
  const review = evidence.value?.detail.review
  if (!review) return []
  return [
    { label: '复盘日期', value: review.reviewDate },
    { label: '净盈亏', value: amountText(review.netPnl) },
    { label: '净收益率', value: formatPercent(review.netReturn) },
    { label: '超额收益', value: formatPercent(review.excessReturn) },
    { label: '买入 / 卖出金额', value: `${amountText(review.buyAmount)} / ${amountText(review.sellAmount)}` },
    { label: '退出原因', value: review.exitReason || '未提供' },
  ]
})

function amountText(value: string | number | null | undefined): string {
  const formatted = formatAmount(value)
  return formatted === '--' ? '--' : `¥ ${formatted}`
}

function orderTitle(order: { name: string; code: string; side: string; qty: string | null }): string {
  const name = order.name || order.code || '未知标的'
  const security = order.name && order.code ? `${name}（${order.code}）` : name
  return `${security} · ${sideLabel(order.side)} ${order.qty || '--'} 股`
}

function orderDetails(order: { accountId: string; filledQty: string | null; qty: string | null; avgFillPrice: string | null; filledAmount: string | null; tradeDate: string; orderId: string; decisionId: string | null }): ArchiveDetailItem[] {
  return [
    { label: '执行账户', value: order.accountId },
    { label: '成交 / 委托数量', value: `${order.filledQty || '0'} / ${order.qty || '--'} 股` },
    { label: '平均成交价', value: amountText(order.avgFillPrice) },
    { label: '成交金额', value: amountText(order.filledAmount) },
    { label: '交易日', value: order.tradeDate },
    { label: '委托 ID', value: order.orderId, copy: true },
    { label: '关联决策 ID', value: order.decisionId, copy: Boolean(order.decisionId) },
  ]
}

async function selectDecision(decisionId: string, updateRoute = true): Promise<void> {
  if (!decisionId) return
  if (updateRoute) void router.replace({ query: { ...route.query, decisionId } })
  if (selectedDecisionId.value === decisionId && evidence.value?.detail.decision.decisionId === decisionId) return
  selectedDecisionId.value = decisionId
  evidenceState.reset()
  await evidenceState.execute(decisionId)
}

async function load(): Promise<void> {
  const result = await state.execute()
  if (!result?.decisions.length) {
    selectedDecisionId.value = ''
    evidenceState.reset()
    return
  }
  const queryId = typeof route.query.decisionId === 'string' ? route.query.decisionId : ''
  const selected = result.decisions.find((item) => item.decisionId === queryId)
    ?? result.decisions.find(isPendingDecision)
    ?? result.decisions[0]
  if (selected) await selectDecision(selected.decisionId, false)
}

onMounted(() => { void load() })
</script>

<template>
  <ArchiveModulePage
    title="决策档案"
    kicker="DECISION EVIDENCE / HUMAN INDEX"
    description="按规则名称、日期和状态定位决策，沿标的、方向、数量与金额阅读完整证据。技术编号仅作为可复制的辅助信息。"
  >
    <template #actions>
      <router-link class="archive-button" to="/archive">返回今日工作</router-link>
      <button class="archive-button" type="button" @click="load">重新读取</button>
      <router-link v-if="selectedDecisionId" class="archive-button archive-button--primary" data-testid="open-decision-360" :to="`/quant/decisions/${encodeURIComponent(selectedDecisionId)}`">进入 Decision 360 <span>↗</span></router-link>
    </template>

    <ArchiveMetricGrid :columns="3">
      <ArchiveMetric label="决策档案" code="LIMIT 100" :value="state.data.value ? cards.length : '--'" hint="当前真实查询返回的档案数量" />
      <ArchiveMetric label="等待处理" code="DRAFT / CONFIRMED" :value="state.data.value ? pendingCount : '--'" :tone="pendingCount ? 'warning' : 'neutral'" hint="待确认或待执行决策" />
      <ArchiveMetric label="已经闭环" code="CLOSED" :value="state.data.value ? closedCount : '--'" tone="success" hint="可从成交与复盘证据开始阅读" />
    </ArchiveMetricGrid>

    <ArchiveDataState :loading="state.loading.value && !state.data.value" :error="state.error.value && !state.data.value ? state.error.value : ''" :empty="Boolean(state.data.value && cards.length === 0)" empty-text="当前没有真实决策档案" @retry="load">
      <div class="decision-workspace" data-testid="archive-decisions">
        <aside class="decision-index" aria-label="决策档案索引">
          <header><span class="archive-eyebrow">HUMAN INDEX / 决策索引</span><strong>{{ filteredCards.length }} / {{ cards.length }}</strong></header>
          <div class="decision-filters">
            <label><span>检索规则、账户或日期</span><input v-model="query" type="search" placeholder="例如：规则名称、2026-12" /></label>
            <label><span>状态</span><select v-model="status"><option value="">全部状态</option><option value="DRAFT">待确认</option><option value="CONFIRMED">待执行</option><option value="CLOSED">已闭环</option><option value="CANCELLED">已取消</option></select></label>
          </div>
          <div v-if="filteredCards.length" class="decision-index__list">
            <article v-for="card in filteredCards" :key="card.decision.decisionId" class="decision-index-card" :class="{ 'is-active': selectedDecisionId === card.decision.decisionId }" data-testid="decision-record">
              <button type="button" class="decision-index-card__select" @click="selectDecision(card.decision.decisionId)">
                <span class="decision-index-card__top"><small>{{ card.decision.decisionDate }}</small><ArchiveStatus :status="card.decision.status" /></span>
                <strong data-testid="decision-card-title">{{ card.title }}</strong>
                <span class="decision-index-card__account">{{ card.accountName }} · 预算 {{ amountText(card.decision.totalBudget) }}</span>
              </button>
              <ArchiveTechnicalId label="决策 ID" :value="card.decision.decisionId" />
            </article>
          </div>
          <div v-else class="decision-index__empty">没有匹配的决策，请调整检索条件。</div>
        </aside>

        <section v-if="selectedCard" class="decision-evidence" data-testid="decision-evidence">
          <header class="decision-evidence__hero">
            <div><span class="archive-eyebrow">SELECTED EVIDENCE / 当前证据链</span><h2>{{ currentTitle }}</h2><p>{{ selectedCard.decision.note || '阅读买前计划、实际委托、成交与复盘，核对决策是否完整闭环。' }}</p></div>
            <ArchiveStatus :status="selectedCard.decision.status" />
          </header>
          <ArchiveDetailGrid :items="decisionDetails" :columns="3" />

          <ArchiveDataState :loading="evidenceState.loading.value" :error="evidenceState.error.value" loading-text="正在读取规则、运行、委托与成交证据" @retry="selectDecision(selectedDecisionId, false)">
            <div v-if="evidence" class="evidence-timeline">
              <section class="evidence-step" data-testid="rule-evidence">
                <header><span>01</span><div><small>RULE BLUEPRINT</small><h3>规则依据</h3></div><ArchiveStatus v-if="evidence.rule" :status="evidence.rule.status" /><span v-else class="evidence-step__count">{{ evidence.detail.decision.source === 'MANUAL' ? '不适用' : '未记录' }}</span></header>
                <div v-if="evidence.rule" class="evidence-step__body"><h4>{{ evidence.rule.ruleName }}</h4><p>{{ evidence.rule.description || '该规则未提供描述。' }}</p><ArchiveDetailGrid :items="[{ label: '规则类型', value: evidence.rule.ruleType }, { label: '版本', value: `v${evidence.rule.version}` }, { label: '最近更新', value: formatDateTime(evidence.rule.updatedAt) }, { label: '规则 ID', value: evidence.rule.ruleId, copy: true }]" /></div>
                <div v-else class="evidence-step__body"><div class="evidence-empty" data-testid="empty-rule">{{ evidence.detail.decision.source === 'MANUAL' ? '手工决策由人工填写决策项，不依赖规则或规则版本。' : '该决策未记录可用规则，不能补造规则依据。' }}</div></div>
              </section>

              <section class="evidence-step" data-testid="run-evidence">
                <header><span>02</span><div><small>RUN SNAPSHOT</small><h3>研究运行</h3></div><ArchiveStatus v-if="evidence.run" :status="evidence.run.run.status" /><span v-else class="evidence-step__count">{{ evidence.detail.decision.source === 'MANUAL' ? '不适用' : '未记录' }}</span></header>
                <div v-if="evidence.run" class="evidence-step__body"><h4>{{ evidence.rule?.ruleName || '研究规则' }} · {{ evidence.run.run.tradeDate }}</h4><p>从 {{ evidence.run.run.universeSize }} 只标的中筛选出 {{ evidence.run.run.hitCount }} 只，运行结果保留逐项指标。</p><ArchiveDetailGrid :items="[{ label: '样本范围', value: `${evidence.run.run.universeSize} 只` }, { label: '命中数量', value: `${evidence.run.run.hitCount} 只` }, { label: '运行时间', value: formatDateTime(evidence.run.run.createdAt) }, { label: '运行 ID', value: evidence.run.run.runId, copy: true }]" /></div>
                <div v-else class="evidence-step__body"><div class="evidence-empty" data-testid="empty-run">{{ evidence.detail.decision.source === 'MANUAL' ? '手工决策没有研究运行，本页仍继续读取 decisionId 显式关联的执行证据。' : '该决策未记录研究运行，不能补造样本范围或命中结果。' }}</div></div>
              </section>

              <section class="evidence-step">
                <header><span>03</span><div><small>BUY PLAN</small><h3>买前决策</h3></div><ArchiveStatus :status="evidence.detail.decision.status" /></header>
                <div class="evidence-step__body"><h4>{{ evidence.detail.items.length }} 只标的的买卖计划</h4><p>方向、数量、参考价格与预计金额均来自真实决策项。</p><ArchiveRecordTable :rows="evidence.detail.items" :columns="decisionItemColumns" row-key="code" empty-text="该决策没有买前标的明细" /></div>
              </section>

              <section class="evidence-step">
                <header><span>04</span><div><small>ORDER EVIDENCE</small><h3>委托执行</h3></div><span class="evidence-step__count">{{ evidence.orders.length }} 笔</span></header>
                <div class="evidence-step__body">
                  <div v-if="evidence.orders.length" class="execution-records">
                    <article v-for="order in evidence.orders" :key="order.orderId" class="execution-record"><div class="execution-record__heading"><h4>{{ orderTitle(order) }}</h4><ArchiveStatus :status="order.status" /></div><p>{{ order.rejectReason || `${order.executionPolicy || '未提供执行口径'} · 实际成交 ${order.filledQty || '0'} 股` }}</p><ArchiveDetailGrid :items="orderDetails(order)" :columns="3" /></article>
                  </div>
                  <div v-else class="evidence-empty" data-testid="empty-orders">没有 trade_order.decisionId 与当前决策精确关联的委托，因此没有正式执行证据。</div>
                  <aside v-if="evidence.legacyCompat" class="legacy-compat" data-testid="legacy-compat">
                    <strong>LEGACY / 历史兼容提示</strong>
                    <p>{{ evidence.legacyCompat.notice }}</p>
                    <p>旧 strategy 文本命中 {{ evidence.legacyCompat.strategyMatchedOrderIds.length }} 笔；这些记录未纳入本页正式委托与成交统计。</p>
                    <details v-if="evidence.legacyCompat.strategyMatchedOrderIds.length"><summary>查看历史命中 ID（非关联依据）</summary><div class="legacy-compat__ids"><ArchiveTechnicalId v-for="orderId in evidence.legacyCompat.strategyMatchedOrderIds" :key="orderId" label="旧委托 ID" :value="orderId" /></div></details>
                  </aside>
                </div>
              </section>

              <section class="evidence-step">
                <header><span>05</span><div><small>FILL EVIDENCE</small><h3>成交与入账</h3></div><span class="evidence-step__count">{{ fills.length }} 笔</span></header>
                <div class="evidence-step__body"><ArchiveRecordTable v-if="fills.length" :rows="fills" :columns="fillColumns" row-key="fillId" /><div v-else class="evidence-empty" data-testid="empty-fills">尚无关联成交，不生成虚拟成交或入账记录。</div></div>
              </section>

              <section v-if="evidence.detail.review" class="evidence-step">
                <header><span>06</span><div><small>REVIEW</small><h3>复盘结果</h3></div><ArchiveStatus :status="evidence.detail.review.win ? 'SUCCESS' : 'CLOSED'" :label="evidence.detail.review.win ? '盈利复盘' : '已复盘'" /></header>
                <div class="evidence-step__body"><h4>{{ selectedCard.ruleName }} · {{ evidence.detail.review.reviewDate }}</h4><p v-if="evidence.detail.legacy" class="legacy-review-note" data-testid="legacy-review-note">这是 PHASE3-06 前保留的历史复盘，只作旧数据查阅，不证明当前决策已形成 decisionId 显式执行闭环。</p><ArchiveDetailGrid :items="reviewDetails" :columns="3" /></div>
              </section>
            </div>
          </ArchiveDataState>
        </section>
        <section v-else class="decision-evidence decision-evidence--empty"><ArchiveDataState empty empty-text="从左侧选择一份决策，开始阅读证据" /></section>
      </div>
    </ArchiveDataState>
  </ArchiveModulePage>
</template>

<style scoped>
.decision-workspace { display: grid; grid-template-columns: 350px minmax(0, 1fr); align-items: start; border: 1px solid var(--archive-line); }
.decision-index { min-width: 0; border-right: 1px solid var(--archive-line); }
.decision-index > header { display: flex; align-items: center; justify-content: space-between; min-height: 54px; padding: 0 16px; background: var(--archive-paper-deep); border-bottom: 1px solid var(--archive-line); }
.decision-index > header strong { font-family: var(--archive-mono); font-size: 9px; font-weight: 400; }
.decision-filters { display: grid; grid-template-columns: minmax(0, 1fr) 105px; padding: 12px; border-bottom: 1px solid var(--archive-line); gap: 8px; }
.decision-filters label { min-width: 0; }
.decision-filters label > span { display: block; margin-bottom: 6px; color: var(--archive-muted); font-size: 8px; }
.decision-filters input, .decision-filters select { width: 100%; height: 35px; min-width: 0; padding: 0 9px; color: var(--archive-ink); background: rgba(255,255,255,.25); border: 1px solid var(--archive-line); border-radius: 0; font-size: 10px; }
.decision-index-card { display: flex; align-items: stretch; flex-direction: column; width: 100%; min-width: 0; padding: 16px; color: var(--archive-ink); text-align: left; background: transparent; border-bottom: 1px solid var(--archive-line); gap: 10px; }
.decision-index-card:hover { background: rgba(165,111,53,.055); }
.decision-index-card.is-active { background: rgba(165,111,53,.09); box-shadow: 3px 0 0 var(--archive-accent) inset; }
.decision-index-card__select { display: flex; align-items: stretch; flex-direction: column; width: 100%; padding: 0; color: inherit; text-align: left; background: transparent; border: 0; cursor: pointer; gap: 10px; }
.decision-index-card__top { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.decision-index-card__top small { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.decision-index-card__select > strong { font-size: 14px; font-weight: 500; line-height: 1.5; overflow-wrap: anywhere; }
.decision-index-card__account { color: var(--archive-muted); font-size: 9px; line-height: 1.6; }
.decision-index__empty { padding: 50px 20px; color: var(--archive-muted); text-align: center; font-size: 11px; }
.decision-evidence { min-width: 0; padding: 22px; }
.decision-evidence__hero { display: flex; align-items: flex-start; justify-content: space-between; margin-bottom: 20px; padding-bottom: 20px; border-bottom: 1px solid var(--archive-ink); gap: 18px; }
.decision-evidence__hero h2 { margin: 12px 0 8px; font-size: clamp(24px, 2.5vw, 34px); font-weight: 400; letter-spacing: -.04em; line-height: 1.3; }
.decision-evidence__hero p { max-width: 720px; margin: 0; color: var(--archive-muted); font-size: 10px; line-height: 1.7; }
.evidence-timeline { display: flex; flex-direction: column; margin-top: 22px; gap: 18px; }
.evidence-step { border: 1px solid var(--archive-line); }
.evidence-step > header { display: grid; grid-template-columns: 32px minmax(0, 1fr) auto; align-items: center; min-height: 58px; padding: 8px 14px; background: var(--archive-paper-deep); border-bottom: 1px solid var(--archive-line); gap: 10px; }
.evidence-step > header > span:first-child { color: var(--archive-accent); font-family: var(--archive-mono); font-size: 10px; }
.evidence-step > header small { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; letter-spacing: .08em; }
.evidence-step > header h3 { margin: 4px 0 0; font-size: 14px; font-weight: 500; }
.evidence-step__count { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 9px; }
.evidence-step__body { min-width: 0; padding: 18px; }
.evidence-step__body > h4 { margin: 0 0 8px; font-size: 16px; font-weight: 500; line-height: 1.5; }
.evidence-step__body > p { margin: 0 0 16px; color: var(--archive-muted); font-size: 10px; line-height: 1.7; }
.execution-records { display: flex; flex-direction: column; gap: 14px; }
.execution-record { padding: 16px; background: rgba(255,255,255,.2); border: 1px solid var(--archive-line); }
.execution-record__heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; }
.execution-record h4 { margin: 0; font-size: 14px; font-weight: 500; line-height: 1.5; }
.execution-record > p { margin: 9px 0 15px; color: var(--archive-muted); font-size: 10px; line-height: 1.6; }
.evidence-empty { padding: 28px 18px; color: var(--archive-muted); text-align: center; background: rgba(255,255,255,.16); border: 1px dashed var(--archive-line); font-size: 10px; line-height: 1.7; }
.legacy-compat { margin-top: 16px; padding: 16px; color: #76552f; background: rgba(165,111,53,.065); border: 1px solid rgba(165,111,53,.28); }
.legacy-compat > strong { font-family: var(--archive-mono); font-size: 9px; font-weight: 500; }
.legacy-compat p { margin: 9px 0 0; font-size: 10px; line-height: 1.7; }
.legacy-compat details { margin-top: 12px; font-size: 10px; }
.legacy-compat summary { cursor: pointer; }
.legacy-compat__ids { display: flex; align-items: flex-start; flex-direction: column; margin-top: 12px; gap: 8px; }
.legacy-review-note { margin: 0 0 16px !important; padding: 10px 12px; color: #76552f !important; background: rgba(165,111,53,.065); border: 1px solid rgba(165,111,53,.28); }
.decision-evidence--empty { display: grid; place-items: center; min-height: 420px; }
@media (max-width: 1080px) { .decision-workspace { grid-template-columns: 300px minmax(0, 1fr); } .decision-evidence { padding: 16px; } }
@media (max-width: 850px) { .decision-workspace { grid-template-columns: 1fr; } .decision-index { border-right: 0; border-bottom: 1px solid var(--archive-line); } }
@media (max-width: 520px) { .decision-filters { grid-template-columns: 1fr; } .decision-evidence__hero, .execution-record__heading { flex-direction: column; } }
</style>
