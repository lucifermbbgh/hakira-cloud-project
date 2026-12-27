<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDetailItem, ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getDecisionEvidence } from '@/api/decision360'
import { getQuantDecisions, getQuantDecisionStats, getQuantIndustries, getQuantRules } from '@/api/quant'
import type { QuantDecision, QuantDecisionItem, QuantReviewItem } from '@/api/quant'
import type { TradeFill, TradeOrderDetail } from '@/api/trade'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber, formatPercent } from '@/utils/format'
import { executionPolicyText, exitPolicyDetails, logicText, moneyText, pnlTone, ruleTypeText, sideText, tradeDateText } from './model'

defineProps<ArchiveModuleProps>()

const selectedDecisionId = ref('')
const state = useRequest(async () => {
  const [decisions, rules, industries] = await Promise.all([
    getQuantDecisions({ limit: 100 }), getQuantRules(), getQuantIndustries(),
  ])
  return { decisions, rules, industries }
})
const statsState = useRequest(getQuantDecisionStats)
const evidenceState = useRequest(getDecisionEvidence)

const decisions = computed(() => state.data.value?.decisions ?? [])
const stats = computed(() => statsState.data.value)
const evidence = computed(() => evidenceState.data.value)
const selectedDecision = computed(() => evidence.value?.detail.decision ?? decisions.value.find((decision) => decision.decisionId === selectedDecisionId.value))
const ruleMap = computed(() => new Map((state.data.value?.rules ?? []).map((rule) => [rule.ruleId, rule])))
const industryMap = computed(() => new Map((state.data.value?.industries ?? []).map((industry) => [industry.industryCode, industry])))
const review = computed(() => evidence.value?.detail.review ?? null)
const closedCount = computed(() => decisions.value.filter((decision) => decision.status === 'CLOSED').length)
const fills = computed(() => evidence.value?.orders.flatMap((order) => order.fills.map((fill) => ({ ...fill, orderName: order.name, orderId: order.orderId }))) ?? [])
const selectedRuleName = computed(() => selectedDecision.value ? ruleName(selectedDecision.value) : '--')
const selectedIndustryName = computed(() => {
  if (evidence.value?.rule) return industryMap.value.get(evidence.value.rule.industryCode)?.industryName || '未登记行业'
  return selectedDecision.value?.source === 'MANUAL' ? '不适用' : '--'
})

const decisionColumns: ArchiveRecordColumn<QuantDecision>[] = [
  { key: 'ruleName', label: '规则名称与决策摘要' },
  { key: 'decisionDate', label: '决策日期', value: (row) => tradeDateText(row.decisionDate) },
  { key: 'status', label: '状态' },
  { key: 'totalBudget', label: '决策预算', align: 'right', value: (row) => moneyText(row.totalBudget) },
  { key: 'accountId', label: '执行账户' },
  { key: 'maxItems', label: '标的上限', align: 'right', value: (row) => row.maxItems === null ? row.source === 'MANUAL' ? '不适用' : '未记录' : `${row.maxItems} 只` },
  { key: 'dataCutoff', label: '数据截止时间', value: (row) => formatDateTime(row.dataCutoff) },
  { key: 'decisionId', label: '技术索引' },
]

const decisionItemColumns: ArchiveRecordColumn<QuantDecisionItem>[] = [
  { key: 'rankNo', label: '排名', align: 'center', value: (row) => `第 ${row.rankNo} 名` },
  { key: 'name', label: '标的名称', value: (row) => row.name || '未命名标的' },
  { key: 'code', label: '证券代码' },
  { key: 'score', label: '评分', align: 'right', value: (row) => formatNumber(row.score) },
  { key: 'triggered', label: '运行结论' },
  { key: 'targetWeight', label: '目标权重', align: 'right', value: (row) => formatPercent(row.targetWeight) },
  { key: 'plannedQty', label: '计划数量', align: 'right', value: (row) => `${formatNumber(row.plannedQty, 0)} 股` },
  { key: 'referencePrice', label: '参考价格', align: 'right', value: (row) => moneyText(row.referencePrice) },
  { key: 'estimatedAmount', label: '预计金额', align: 'right', value: (row) => moneyText(row.estimatedAmount) },
]

const orderColumns: ArchiveRecordColumn<TradeOrderDetail>[] = [
  { key: 'name', label: '标的名称', value: (row) => row.name || '未命名标的' },
  { key: 'code', label: '证券代码' },
  { key: 'side', label: '买卖方向', value: (row) => sideText(row.side) },
  { key: 'orderType', label: '委托类型', value: (row) => row.orderType === 'MARKET' ? '市价委托' : row.orderType === 'LIMIT' ? '限价委托' : row.orderType },
  { key: 'qty', label: '委托数量', align: 'right', value: (row) => quantityText(row.qty) },
  { key: 'filledQty', label: '成交数量', align: 'right', value: (row) => quantityText(row.filledQty) },
  { key: 'avgFillPrice', label: '平均成交价', align: 'right', value: (row) => moneyText(row.avgFillPrice) },
  { key: 'status', label: '执行状态' },
  { key: 'tradeDate', label: '交易日', value: (row) => tradeDateText(row.tradeDate) },
  { key: 'executionPolicy', label: '执行口径', value: (row) => executionPolicyText(row.executionPolicy) },
  { key: 'orderId', label: '技术索引' },
]

type EvidenceFill = TradeFill & { orderName: string; orderId: string }
const fillColumns: ArchiveRecordColumn<EvidenceFill>[] = [
  { key: 'name', label: '标的名称', value: (row) => row.name || row.orderName || '未命名标的' },
  { key: 'side', label: '买卖方向', value: (row) => sideText(row.side) },
  { key: 'qty', label: '成交数量', align: 'right', value: (row) => quantityText(row.qty) },
  { key: 'price', label: '成交价格', align: 'right', value: (row) => moneyText(row.price) },
  { key: 'amount', label: '成交金额', align: 'right', value: (row) => moneyText(row.amount) },
  { key: 'commission', label: '佣金', align: 'right', value: (row) => moneyText(row.commission) },
  { key: 'stampDuty', label: '印花税', align: 'right', value: (row) => moneyText(row.stampDuty) },
  { key: 'transferFee', label: '过户费', align: 'right', value: (row) => moneyText(row.transferFee) },
  { key: 'tradeTime', label: '成交时间', value: (row) => `${tradeDateText(row.tradeDate)} ${row.tradeTime || ''}`.trim() },
  { key: 'voucherNo', label: '凭证号', value: (row) => row.voucherNo || '尚未关联' },
  { key: 'entryId', label: '入账标识', value: (row) => row.entryId || '尚未关联' },
  { key: 'fillId', label: '技术索引' },
]

const reviewColumns: ArchiveRecordColumn<QuantReviewItem>[] = [
  { key: 'name', label: '标的名称', value: (row) => row.name || '未命名标的' },
  { key: 'code', label: '证券代码' },
  { key: 'buyQty', label: '买入数量', align: 'right', value: (row) => quantityText(row.buyQty) },
  { key: 'sellQty', label: '卖出数量', align: 'right', value: (row) => quantityText(row.sellQty) },
  { key: 'buyAvgPrice', label: '买入均价', align: 'right', value: (row) => moneyText(row.buyAvgPrice) },
  { key: 'sellAvgPrice', label: '卖出均价', align: 'right', value: (row) => moneyText(row.sellAvgPrice) },
  { key: 'buyAmount', label: '买入金额', align: 'right', value: (row) => moneyText(row.buyAmount) },
  { key: 'sellAmount', label: '卖出金额', align: 'right', value: (row) => moneyText(row.sellAmount) },
  { key: 'buyFees', label: '买入费用', align: 'right', value: (row) => moneyText(row.buyFees) },
  { key: 'sellFees', label: '卖出费用', align: 'right', value: (row) => moneyText(row.sellFees) },
  { key: 'netPnl', label: '净盈亏', align: 'right', value: (row) => moneyText(row.netPnl, true) },
  { key: 'netReturn', label: '净收益率', align: 'right', value: (row) => formatPercent(row.netReturn) },
  { key: 'mae', label: '最大不利变动', align: 'right', value: (row) => formatPercent(row.mae) },
  { key: 'mfe', label: '最大有利变动', align: 'right', value: (row) => formatPercent(row.mfe) },
  { key: 'openGapPct', label: '开盘缺口', align: 'right', value: (row) => formatPercent(row.openGapPct) },
]

const decisionDetails = computed<ArchiveDetailItem[]>(() => {
  const decision = selectedDecision.value
  if (!decision) return []
  const manual = decision.source === 'MANUAL'
  return [
    { label: '决策来源', value: manual ? '手工决策' : '规则决策' },
    { label: '规则名称', value: selectedRuleName.value },
    { label: '决策日期', value: tradeDateText(decision.decisionDate) },
    { label: '执行账户', value: decision.accountId },
    { label: '决策预算', value: moneyText(decision.totalBudget) },
    { label: '标的数量上限', value: decision.maxItems === null ? manual ? '不适用' : '未记录（未知）' : `${decision.maxItems} 只` },
    { label: '规则版本', value: manual ? '不适用' : decision.ruleVersion === null ? '未记录（未知）' : `v${decision.ruleVersion}` },
    { label: '数据截止', value: formatDateTime(decision.dataCutoff) },
    { label: '创建时间', value: formatDateTime(decision.createdAt) },
    { label: '最近更新', value: formatDateTime(decision.updatedAt) },
    { label: '决策 ID', value: decision.decisionId, copy: true },
    { label: '规则 ID', value: decision.ruleId || (manual ? '不适用' : '未记录（未知）'), copy: Boolean(decision.ruleId) },
    { label: '运行 ID', value: decision.runId || (manual ? '不适用' : '未记录（未知）'), copy: Boolean(decision.runId) },
  ]
})

const reviewDetails = computed<ArchiveDetailItem[]>(() => {
  if (!review.value) return []
  return [
    { label: '复盘日期', value: tradeDateText(review.value.reviewDate) },
    { label: '复盘结论', value: review.value.win ? '本次复盘为盈利' : '本次复盘未盈利' },
    { label: '开盘缺口', value: formatPercent(review.value.openGapPct) },
    { label: '退出原因', value: review.value.exitReason || '未提供' },
    { label: '后续处理', value: review.value.followUp || '未提供' },
    { label: '后续说明', value: review.value.followUpNote || '未提供' },
    { label: '复盘记录委托 / 成交', value: `${review.value.orderCount} / ${review.value.fillCount} 笔` },
    { label: '复盘创建时间', value: formatDateTime(review.value.createdAt) },
    { label: '复盘 ID', value: review.value.reviewId, copy: true },
  ]
})

function quantityText(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === '') return '--'
  return `${formatNumber(Number(value), 0)} 股`
}

function ruleName(decision: QuantDecision): string {
  if (decision.source === 'MANUAL') return '手工决策'
  if (evidence.value?.detail.decision.decisionId === decision.decisionId && evidence.value.rule) return evidence.value.rule.ruleName || '未命名规则'
  return decision.ruleId ? ruleMap.value.get(decision.ruleId)?.ruleName || '未登记规则' : '规则未记录'
}

async function selectDecision(decisionId: string): Promise<void> {
  selectedDecisionId.value = decisionId
  evidenceState.reset()
  if (!decisionId) return
  await evidenceState.execute(decisionId)
}

async function load(): Promise<void> {
  selectedDecisionId.value = ''
  evidenceState.reset()
  const [result] = await Promise.all([state.execute(), statsState.execute({})])
  if (!result) return
  const selected = result.decisions.find((decision) => decision.status === 'CLOSED') ?? result.decisions[0]
  if (selected) await selectDecision(selected.decisionId)
}

onMounted(() => { void load() })
</script>

<template>
  <ArchiveModulePage
    class="quant-archive"
    data-testid="archive-domain-module"
    data-module-id="quant-decisions"
    title="量化决策与复盘档案"
    kicker="DECISION REVIEW / HUMAN EVIDENCE"
    description="以规则名、日期、预算和决策摘要定位真实档案，阅读买前计划、执行证据与逐股复盘。优先选择已闭环样本，全程只读。"
  >
    <template #actions><span class="archive-eyebrow">LIMIT 100 / READ ONLY</span><button class="archive-button" type="button" @click="load">重新读取</button></template>

    <section class="archive-panel" data-testid="decision-stats">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">01 / DECISION STATISTICS</span><h2>真实决策统计</h2><p>统计接口的全账户累计口径，与下方限量列表的记录数可能不同。</p></div></header>
      <div class="archive-panel__body quant-archive__section-stack">
        <ArchiveDataState :loading="statsState.loading.value && !stats" :error="statsState.error.value" @retry="statsState.execute({})">
          <ArchiveMetricGrid :columns="4">
            <ArchiveMetric label="决策 / 已复盘" code="SAMPLES" :value="stats ? `${stats.decisions} / ${stats.reviewed}` : '--'" hint="决策总数与已形成复盘的样本数" />
            <ArchiveMetric label="复盘胜率" code="WIN RATE" :value="formatPercent(stats?.winRate)" hint="仅基于已复盘样本" />
            <ArchiveMetric label="累计净盈亏" code="NET PNL" :value="moneyText(stats?.cumulativeNetPnl, true)" :tone="pnlTone(stats?.cumulativeNetPnl)" hint="真实复盘累计结果" />
            <ArchiveMetric label="累计费用" code="FEES" :value="moneyText(stats?.cumulativeFees)" hint="买卖费用累计" />
          </ArchiveMetricGrid>
          <ArchiveMetricGrid :columns="4">
            <ArchiveMetric label="平均净收益率" code="AVG RETURN" :value="formatPercent(stats?.avgNetReturn)" />
            <ArchiveMetric label="平均超额收益" code="EXCESS RETURN" :value="formatPercent(stats?.avgExcessReturn)" />
            <ArchiveMetric label="盈亏因子" code="PROFIT FACTOR" :value="formatNumber(stats?.profitFactor)" />
            <ArchiveMetric label="最大回撤" code="MAX DRAWDOWN" :value="formatPercent(stats?.maxDrawdownPct)" tone="warning" />
          </ArchiveMetricGrid>
        </ArchiveDataState>
      </div>
    </section>

    <ArchiveDataState :loading="state.loading.value && !state.data.value" :error="state.error.value" :empty="Boolean(state.data.value && decisions.length === 0)" empty-text="当前没有真实量化决策" @retry="load">
      <section class="archive-panel">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / DECISION REGISTER</span><h2>决策档案目录</h2><p>{{ decisions.length }} 条真实记录 · 已闭环 {{ closedCount }} 条 · LIMIT 100 · 非分页结果</p></div></header>
        <div class="archive-panel__body">
          <ArchiveRecordTable :rows="decisions" :columns="decisionColumns" row-key="decisionId" data-testid="decision-table" @row-click="selectDecision($event.decisionId)">
            <template #cell-ruleName="{ row }"><strong>{{ ruleName(row) }}</strong><span class="quant-archive__secondary">{{ row.note || '买前计划、执行证据与复盘档案' }}</span></template>
            <template #cell-decisionDate="{ row }"><button type="button" class="quant-archive__table-link" :class="{ 'is-active': selectedDecisionId === row.decisionId }" data-testid="decision-record" @click.stop="selectDecision(row.decisionId)"><strong>{{ tradeDateText(row.decisionDate) }}</strong><span class="quant-archive__secondary">{{ selectedDecisionId === row.decisionId ? '当前证据档案' : '点击阅读证据' }}</span></button></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
            <template #cell-totalBudget="{ row }"><span class="quant-archive__mono">{{ moneyText(row.totalBudget) }}</span></template>
            <template #cell-decisionId="{ row }"><ArchiveTechnicalId label="决策 ID" :value="row.decisionId" /></template>
          </ArchiveRecordTable>
          <p class="quant-archive__notice">列表为服务端最多 100 条的限量查询，没有构造分页或补造记录。选择一行后，通过决策详情、规则、运行及真实委托接口读取证据。</p>
        </div>
      </section>

      <section v-if="selectedDecision" class="archive-panel" data-testid="decision-evidence">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">03 / SELECTED EVIDENCE</span><h2>{{ selectedRuleName }} · {{ tradeDateText(selectedDecision.decisionDate) }}</h2><p>{{ selectedDecision.note || '该决策未填写备注，以下展示已记录的买前与执行事实。' }}</p></div><ArchiveStatus :status="selectedDecision.status" /></header>
        <div class="archive-panel__body quant-archive__section-stack">
          <ArchiveMetricGrid :columns="4">
            <ArchiveMetric label="决策预算" code="BUDGET" :value="moneyText(selectedDecision.totalBudget)" :hint="`${selectedDecision.accountId} · ${selectedDecision.maxItems === null ? selectedDecision.source === 'MANUAL' ? '手工决策无标的上限' : '标的上限未记录' : `最多 ${selectedDecision.maxItems} 只`}`" />
            <ArchiveMetric label="买前标的" code="BUY PLAN" :value="evidence ? evidence.detail.items.length : '--'" hint="真实买前决策项数量" />
            <ArchiveMetric label="关联委托 / 成交" code="EXECUTION" :value="evidence ? `${evidence.orders.length} / ${fills.length}` : '--'" hint="按 decisionId 精确关联" />
            <ArchiveMetric label="复盘净盈亏" code="REVIEW PNL" :value="review ? moneyText(review.netPnl, true) : '--'" :tone="pnlTone(review?.netPnl)" :hint="review ? `净收益率 ${formatPercent(review.netReturn)}` : '尚未形成复盘记录'" />
          </ArchiveMetricGrid>
          <ArchiveDetailGrid :items="decisionDetails" :columns="3" />

          <ArchiveDataState :loading="evidenceState.loading.value" :error="evidenceState.error.value" loading-text="正在读取规则、运行、买前、委托与成交证据" @retry="selectDecision(selectedDecisionId)">
            <template v-if="evidence">
              <div class="quant-archive__evidence-grid">
                <article class="quant-archive__evidence-card" data-testid="quant-rule-evidence">
                  <template v-if="evidence.rule"><span class="archive-eyebrow">RULE EVIDENCE / 规则依据</span><h3>{{ evidence.rule.ruleName || '未命名规则' }}</h3><p>{{ evidence.rule.description || '该规则未提供说明。' }}</p>
                    <ArchiveDetailGrid :items="[{ label: '规则类型', value: ruleTypeText(evidence.rule.ruleType) }, { label: '组合逻辑', value: logicText(evidence.rule.logicOp) }, { label: '适用行业', value: selectedIndustryName }, { label: '规则版本', value: `v${evidence.rule.version}` }, { label: '条件条目', value: `${evidence.rule.items.length} 项` }, { label: '最近更新', value: formatDateTime(evidence.rule.updatedAt) }, { label: '规则 ID', value: evidence.rule.ruleId, copy: true }]" />
                  </template>
                  <template v-else><span class="archive-eyebrow">RULE EVIDENCE / 规则依据</span><h3>{{ selectedDecision.source === 'MANUAL' ? '手工决策 · 规则不适用' : '规则未记录' }}</h3><p>{{ selectedDecision.source === 'MANUAL' ? '人工填写决策项，不请求或补造规则依据。' : '当前决策没有可读取的规则记录。' }}</p></template>
                </article>
                <article class="quant-archive__evidence-card" data-testid="quant-run-evidence">
                  <template v-if="evidence.run"><span class="archive-eyebrow">RUN EVIDENCE / 研究运行</span><h3>{{ evidence.rule?.ruleName || '研究规则' }} · {{ tradeDateText(evidence.run.run.tradeDate) }}</h3><p>从 {{ evidence.run.run.universeSize }} 只标的中得到 {{ evidence.run.run.hitCount }} 只命中结果，保留 {{ evidence.run.results.length }} 条逐项结果。</p>
                    <ArchiveDetailGrid :items="[{ label: '运行状态', value: evidence.run.run.status }, { label: '规则版本', value: evidence.run.run.ruleVersion }, { label: '股票池', value: `${evidence.run.run.universeSize} 只` }, { label: '命中数量', value: `${evidence.run.run.hitCount} 只` }, { label: '平均评分', value: formatNumber(evidence.run.run.avgScore) }, { label: '运行时间', value: formatDateTime(evidence.run.run.createdAt) }, { label: '运行 ID', value: evidence.run.run.runId, copy: true }]" />
                  </template>
                  <template v-else><span class="archive-eyebrow">RUN EVIDENCE / 研究运行</span><h3>{{ selectedDecision.source === 'MANUAL' ? '手工决策 · 运行不适用' : '研究运行未记录' }}</h3><p>{{ selectedDecision.source === 'MANUAL' ? '不请求研究运行，继续读取 decisionId 显式关联的委托与成交。' : '当前决策没有可读取的运行记录。' }}</p></template>
                </article>
              </div>

              <section>
                <h3 class="quant-archive__section-title"><span>买前决策项</span><small>{{ evidence.detail.items.length }} 只真实标的</small></h3>
                <ArchiveRecordTable :rows="evidence.detail.items" :columns="decisionItemColumns" row-key="code" empty-text="该决策没有买前标的明细" data-testid="decision-items">
                  <template #cell-name="{ row }"><strong>{{ row.name || '未命名标的' }}</strong><span class="quant-archive__secondary">第 {{ row.rankNo }} 名 · {{ formatNumber(row.score) }} 分</span></template>
                  <template #cell-code="{ row }"><span class="quant-archive__mono">{{ row.code }}</span></template>
                  <template #cell-triggered="{ row }"><ArchiveStatus :status="row.triggered ? 'PASS' : 'CANCELLED'" :label="row.triggered ? '命中 / 入选' : '未命中'" /></template>
                </ArchiveRecordTable>
              </section>

              <section>
                <h3 class="quant-archive__section-title"><span>退出策略与决策说明</span><small>DECISION SNAPSHOT</small></h3>
                <ArchiveDetailGrid :items="exitPolicyDetails(selectedDecision.exitPolicy)" :columns="3" />
                <p class="quant-archive__notice">{{ selectedDecision.note || '未记录额外决策说明。' }}</p>
              </section>

              <section>
                <h3 class="quant-archive__section-title"><span>委托与成交证据</span><small>{{ evidence.orders.length }} 笔委托 / {{ fills.length }} 笔成交</small></h3>
                <ArchiveRecordTable v-if="evidence.orders.length" :rows="evidence.orders" :columns="orderColumns" row-key="orderId" expandable data-testid="decision-orders">
                  <template #cell-name="{ row }"><strong>{{ row.name || '未命名标的' }}</strong><span class="quant-archive__secondary">{{ sideText(row.side) }} · {{ quantityText(row.qty) }}</span></template>
                  <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
                  <template #cell-orderId="{ row }"><ArchiveTechnicalId label="委托 ID" :value="row.orderId" /></template>
                  <template #detail="{ row }">
                    <div class="quant-archive__subtable">
                      <h3 class="quant-archive__section-title"><span>{{ row.name || row.code }} · 成交流水</span><small>{{ row.fills.length }} 笔</small></h3>
                      <ArchiveRecordTable :rows="row.fills.map((fill) => ({ ...fill, orderName: row.name, orderId: row.orderId }))" :columns="fillColumns" row-key="fillId" empty-text="该委托尚无成交流水">
                        <template #cell-fillId="{ row: fill }"><ArchiveTechnicalId label="成交 ID" :value="fill.fillId" /></template>
                      </ArchiveRecordTable>
                    </div>
                  </template>
                </ArchiveRecordTable>
                <div v-else class="quant-archive__empty-note" data-testid="empty-orders">当前决策没有按 decisionId 精确关联的委托，因此没有可展示的成交证据。</div>
                <div v-if="evidence.legacyCompat" class="quant-archive__notice" data-testid="legacy-compat"><strong>LEGACY / 历史兼容提示：</strong>{{ evidence.legacyCompat.notice }} 旧 strategy 文本命中 {{ evidence.legacyCompat.strategyMatchedOrderIds.length }} 笔，不计入上方正式委托与成交。<details v-if="evidence.legacyCompat.strategyMatchedOrderIds.length"><summary>查看历史命中 ID（非关联依据）</summary><ArchiveTechnicalId v-for="orderId in evidence.legacyCompat.strategyMatchedOrderIds" :key="orderId" label="旧委托 ID" :value="orderId" /></details></div>
              </section>

              <section data-testid="decision-review">
                <h3 class="quant-archive__section-title"><span>复盘报告与逐股结果</span><small>{{ review ? tradeDateText(review.reviewDate) : '尚未复盘' }}</small></h3>
                <template v-if="review">
                  <p v-if="evidence.detail.legacy" class="quant-archive__notice" data-testid="legacy-review-note">这是 PHASE3-06 前保留的历史复盘，只作旧数据查阅，不证明 decisionId 显式执行链已闭环。</p>
                  <div class="quant-archive__hero">
                    <div><span class="archive-eyebrow">HUMAN REVIEW SUMMARY</span><h2>{{ selectedRuleName }} · {{ tradeDateText(review.reviewDate) }}</h2><p>买入 {{ moneyText(review.buyAmount) }}，卖出 {{ moneyText(review.sellAmount) }}，费用 {{ moneyText(review.fees) }}；净盈亏 {{ moneyText(review.netPnl, true) }}，净收益率 {{ formatPercent(review.netReturn) }}，相对基准超额 {{ formatPercent(review.excessReturn) }}。退出原因：{{ review.exitReason || '未提供' }}。</p></div>
                    <ArchiveStatus :status="review.win ? 'SUCCESS' : 'CLOSED'" :label="review.win ? '盈利复盘' : '已复盘'" />
                  </div>
                  <div class="quant-archive__section-stack">
                    <ArchiveMetricGrid :columns="5">
                      <ArchiveMetric label="买入金额" code="BUY" :value="moneyText(review.buyAmount)" />
                      <ArchiveMetric label="卖出金额" code="SELL" :value="moneyText(review.sellAmount)" />
                      <ArchiveMetric label="费用合计" code="FEES" :value="moneyText(review.fees)" />
                      <ArchiveMetric label="毛盈亏" code="GROSS PNL" :value="moneyText(review.grossPnl, true)" :tone="pnlTone(review.grossPnl)" />
                      <ArchiveMetric label="净盈亏" code="NET PNL" :value="moneyText(review.netPnl, true)" :tone="pnlTone(review.netPnl)" />
                    </ArchiveMetricGrid>
                    <ArchiveMetricGrid :columns="5">
                      <ArchiveMetric label="净收益率" code="NET RETURN" :value="formatPercent(review.netReturn)" />
                      <ArchiveMetric label="基准收益率" code="BENCHMARK" :value="formatPercent(review.benchmarkReturn)" />
                      <ArchiveMetric label="超额收益率" code="EXCESS" :value="formatPercent(review.excessReturn)" />
                      <ArchiveMetric label="最大不利变动" code="MAE" :value="formatPercent(review.mae)" tone="warning" />
                      <ArchiveMetric label="最大有利变动" code="MFE" :value="formatPercent(review.mfe)" tone="success" />
                    </ArchiveMetricGrid>
                    <ArchiveDetailGrid :items="reviewDetails" :columns="3" />
                    <ArchiveRecordTable :rows="review.items" :columns="reviewColumns" row-key="code" empty-text="复盘报告没有逐股明细" data-testid="review-items">
                      <template #cell-name="{ row }"><strong>{{ row.name || '未命名标的' }}</strong><span class="quant-archive__secondary">净盈亏 {{ moneyText(row.netPnl, true) }}</span></template>
                      <template #cell-code="{ row }"><span class="quant-archive__mono">{{ row.code }}</span></template>
                      <template #cell-netPnl="{ row }"><span :class="row.netPnl > 0 ? 'quant-archive__money--positive' : row.netPnl < 0 ? 'quant-archive__money--negative' : ''">{{ moneyText(row.netPnl, true) }}</span></template>
                    </ArchiveRecordTable>
                  </div>
                </template>
                <ArchiveDataState v-else empty empty-text="该决策尚未形成真实复盘记录，不生成推测盈亏或复盘结论" />
              </section>
            </template>
          </ArchiveDataState>
        </div>
      </section>
    </ArchiveDataState>
  </ArchiveModulePage>
</template>
