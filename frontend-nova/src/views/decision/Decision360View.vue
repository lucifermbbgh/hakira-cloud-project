<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getDecisionEvidence } from '@/api/decision360'
import { getNextTradingDay } from '@/api/market'
import { previewQuantDecision } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import MetricCard from '@/components/common/MetricCard.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import EvidenceChain from '@/components/decision/EvidenceChain.vue'
import type { EvidenceNode } from '@/components/decision/EvidenceChain.vue'
import ReviewReport from '@/components/decision/ReviewReport.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatPercent } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const activeTab = ref(typeof route.query.tab === 'string' && ['overview', 'execution', 'preview', 'review'].includes(route.query.tab) ? route.query.tab : 'overview')
const previewDate = ref('')
const state = useRequest(getDecisionEvidence)
const calendarState = useRequest(getNextTradingDay)
const previewState = useRequest(previewQuantDecision)
const evidence = computed(() => state.data.value)
const decision = computed(() => evidence.value?.detail.decision)
const maxItemsLabel = computed(() => {
  const current = decision.value
  if (!current) return '--'
  if (current.maxItems !== null) return `MAX ITEMS ${current.maxItems}`
  return current.source === 'MANUAL' ? '手工决策不适用标的上限' : '标的上限未记录'
})
const ruleVersionLabel = computed(() => {
  const current = decision.value
  if (!current) return '--'
  if (current.source === 'MANUAL') return '手工决策 / 规则不适用'
  return `${current.ruleId || '规则未记录'} / ${current.ruleVersion === null ? '版本未记录' : `v${current.ruleVersion}`}`
})
const fills = computed(() => evidence.value?.orders.flatMap((order) => order.fills.map((fill) => ({ ...fill, name: fill.name || order.name }))) ?? [])
async function loadPreviewCalendar(): Promise<void> {
  if (!decision.value) return
  const result = await calendarState.execute(decision.value.decisionDate)
  previewDate.value = result?.nextTradeDate ?? ''
}
async function load(): Promise<void> {
  previewState.reset()
  previewDate.value = ''
  const result = await state.execute(String(route.params.decisionId))
  if (result) {
    await loadPreviewCalendar()
    if (activeTab.value === 'preview' && previewDate.value) void previewState.execute(result.detail.decision.decisionId, previewDate.value)
  }
}
function loadPreview(): void {
  if (decision.value && previewDate.value) void previewState.execute(decision.value.decisionId, previewDate.value)
}
function selectEvidence(node: EvidenceNode): void {
  activeTab.value = ['orders', 'fills'].includes(node) ? 'execution' : node === 'review' ? 'review' : 'overview'
}
watch(activeTab, (tab) => {
  void router.replace({ query: { tab } })
  if (tab === 'preview' && decision.value && previewDate.value && !previewState.data.value && !previewState.loading.value) loadPreview()
})
watch(() => route.params.decisionId, (value, previous) => { if (value !== previous && value) void load() })
onMounted(load)
</script>

<template>
  <div class="page-stack decision-360" data-testid="decision-360">
    <PageHeader kicker="DECISION 360 / EVIDENCE GRAPH" title="Decision 360" description="沿真实 ID 追溯规则、运行、决策、委托、成交和复盘。关系来自明确关联，不推断不存在的因果。">
      <el-button plain @click="router.push('/quant/research/decisions')">← 返回决策档案</el-button>
      <StatusTag v-if="decision" :status="decision.status" />
    </PageHeader>
    <DataState :loading="state.loading.value && !evidence" :error="state.error.value" :empty="!state.loading.value && !state.error.value && !evidence" @retry="load">
      <template v-if="evidence && decision">
        <section class="decision-identity nova-panel nova-enter">
          <div class="decision-identity__main"><span class="kicker">DECISION IDENTIFIER</span><h2>{{ decision.decisionId }}</h2><p>{{ decision.note || '未填写决策备注' }}</p></div>
          <div class="decision-identity__grid"><div><span>ACCOUNT</span><strong>{{ decision.accountId }}</strong></div><div><span>DECISION DATE</span><strong>{{ decision.decisionDate }}</strong></div><div><span>DATA CUTOFF</span><strong>{{ formatDateTime(decision.dataCutoff) }}</strong></div><div><span>UPDATED AT</span><strong>{{ formatDateTime(decision.updatedAt) }}</strong></div></div>
        </section>
        <div class="metric-grid decision-metrics">
          <MetricCard label="TOTAL BUDGET" code="预算"><MoneyText :value="decision.totalBudget" /></MetricCard>
          <MetricCard label="DECISION ITEMS" code="标的" :value="evidence.detail.items.length" :hint="maxItemsLabel" />
          <MetricCard label="LINKED ORDERS" code="委托" :value="evidence.orders.length" :hint="evidence.orders.length ? 'trade_order.decisionId 精确关联' : '尚无 decisionId 显式执行证据'" />
          <MetricCard label="FILLED RECORDS" code="成交" :value="fills.length" :hint="`${fills.filter((item) => item.entryId || item.voucherNo).length} 条带凭证标识`" />
          <MetricCard label="REVIEW NET PNL" code="复盘"><MoneyText v-if="evidence.detail.review" :value="evidence.detail.review.netPnl" signed /><span v-else>--</span></MetricCard>
        </div>
        <EvidenceChain :rule-id="decision.ruleId" :run-id="decision.runId" :decision-id="decision.decisionId" :order-count="evidence.orders.length" :fill-count="fills.length" :review-id="evidence.detail.review?.reviewId" :active="activeTab" @select="selectEvidence" />

        <NovaPanel index="360" title="证据工作区" :subtitle="activeTab.toUpperCase()" class="evidence-workspace">
          <el-tabs v-model="activeTab" class="evidence-tabs">
            <el-tab-pane label="决策与输入 / OVERVIEW" name="overview">
              <div class="overview-grid">
                <section v-if="evidence.rule" class="input-card"><div class="input-card__head"><span class="kicker">01 / RULE BLUEPRINT</span><StatusTag :status="evidence.rule.ruleType" /></div><h3>{{ evidence.rule.ruleName }}</h3><span class="entry-id">{{ evidence.rule.ruleId }}</span><p>{{ evidence.rule.description || '--' }}</p><dl><div><dt>版本</dt><dd>v{{ evidence.rule.version }}</dd></div><div><dt>行业</dt><dd>{{ evidence.rule.industryCode }}</dd></div><div><dt>逻辑</dt><dd>{{ evidence.rule.logicOp }}</dd></div><div><dt>条件项</dt><dd>{{ evidence.rule.items.length }}</dd></div></dl></section>
                <section v-else class="input-card" data-testid="empty-rule"><div class="input-card__head"><span class="kicker">01 / RULE BLUEPRINT</span><StatusTag status="EMPTY" /></div><h3>{{ decision.source === 'MANUAL' ? '手工决策 · 规则不适用' : '规则未记录' }}</h3><p>{{ decision.source === 'MANUAL' ? '人工填写决策项，不请求或补造规则依据。' : '当前决策没有可读取的规则记录。' }}</p></section>
                <section v-if="evidence.run" class="input-card"><div class="input-card__head"><span class="kicker">02 / RUN SNAPSHOT</span><StatusTag :status="evidence.run.run.status" /></div><h3>{{ evidence.run.run.tradeDate }}</h3><span class="entry-id">{{ evidence.run.run.runId }}</span><p>规则 v{{ evidence.run.run.ruleVersion }} · {{ evidence.run.run.industryCode }}</p><dl><div><dt>股票池</dt><dd>{{ evidence.run.run.universeSize }}</dd></div><div><dt>命中</dt><dd>{{ evidence.run.run.hitCount }}</dd></div><div><dt>平均分</dt><dd>{{ evidence.run.run.avgScore?.toFixed(2) ?? '--' }}</dd></div><div><dt>结果行</dt><dd>{{ evidence.run.results.length }}</dd></div></dl></section>
                <section v-else class="input-card" data-testid="empty-run"><div class="input-card__head"><span class="kicker">02 / RUN SNAPSHOT</span><StatusTag status="EMPTY" /></div><h3>{{ decision.source === 'MANUAL' ? '手工决策 · 运行不适用' : '研究运行未记录' }}</h3><p>{{ decision.source === 'MANUAL' ? '不请求研究运行，继续读取 decisionId 显式关联的执行证据。' : '当前决策没有可读取的运行记录。' }}</p></section>
              </div>
              <el-descriptions :column="3" border class="decision-descriptions">
                <el-descriptions-item label="规则 / 版本">{{ ruleVersionLabel }}</el-descriptions-item>
                <el-descriptions-item label="总预算"><MoneyText :value="decision.totalBudget" /></el-descriptions-item>
                <el-descriptions-item label="最大标的数">{{ decision.maxItems === null ? decision.source === 'MANUAL' ? '不适用' : '未记录（未知）' : decision.maxItems }}</el-descriptions-item>
                <el-descriptions-item label="退出策略" :span="3"><span class="code-text">{{ JSON.stringify(decision.exitPolicy) }}</span></el-descriptions-item>
                <el-descriptions-item label="备注" :span="3">{{ decision.note || '--' }}</el-descriptions-item>
              </el-descriptions>
              <div class="table-section-title"><span>买前决策项</span><small>{{ evidence.detail.items.length }} RECORDS</small></div>
              <el-table :data="evidence.detail.items" data-testid="decision-items">
                <el-table-column prop="rankNo" label="排名" width="70" align="center" />
                <el-table-column label="标的" min-width="140"><template #default="{ row }"><strong class="table-primary">{{ row.name }}</strong><div class="entry-id">{{ row.code }}</div></template></el-table-column>
                <el-table-column label="分数" width="90" align="right"><template #default="{ row }">{{ row.score?.toFixed(2) ?? '--' }}</template></el-table-column>
                <el-table-column label="目标权重" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.targetWeight) }}</template></el-table-column>
                <el-table-column prop="plannedQty" label="计划数量" width="105" align="right" />
                <el-table-column prop="referencePrice" label="参考价" width="100" align="right" />
                <el-table-column label="预估金额" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.estimatedAmount" /></template></el-table-column>
                <el-table-column label="触发" width="90"><template #default="{ row }"><StatusTag :status="row.triggered ? 'PASS' : 'SKIP'" /></template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane :label="`执行证据 / ${evidence.orders.length} ORDERS`" name="execution">
              <div v-if="evidence.orders.length === 0" class="notice notice--warning execution-empty" data-testid="no-linked-orders">当前决策没有 trade_order.decisionId = {{ decision.decisionId }} 的显式关联委托。此状态属于执行与闭环缺口，不显示为可复盘。</div>
              <div v-if="evidence.legacyCompat" class="notice notice--warning execution-empty" data-testid="legacy-compat"><strong>LEGACY / 历史兼容提示</strong><p>{{ evidence.legacyCompat.notice }}</p><p>旧 strategy 文本命中 {{ evidence.legacyCompat.strategyMatchedOrderIds.length }} 笔，不计入本页正式委托、成交或复盘关联统计。</p><details v-if="evidence.legacyCompat.strategyMatchedOrderIds.length"><summary>查看历史命中 ID（非关联依据）</summary><div v-for="orderId in evidence.legacyCompat.strategyMatchedOrderIds" :key="orderId" class="entry-id">{{ orderId }}</div></details></div>
              <el-table v-if="evidence.orders.length" :data="evidence.orders" data-testid="evidence-orders">
                <el-table-column type="expand">
                  <template #default="{ row }">
                    <div class="fills-detail"><div class="table-section-title"><span>成交流水 / {{ row.orderId }}</span><small>{{ row.fills.length }} FILLS</small></div>
                      <el-table :data="row.fills" size="small" :data-testid="`evidence-fills-${row.orderId}`">
                        <el-table-column label="成交 ID" min-width="210"><template #default="scope"><span class="entry-id">{{ scope.row.fillId }}</span></template></el-table-column>
                        <el-table-column prop="side" label="方向" width="70" />
                        <el-table-column label="价格 / 数量" width="130" align="right"><template #default="scope">{{ scope.row.price || '--' }} / {{ scope.row.qty || '--' }}</template></el-table-column>
                        <el-table-column label="金额" width="115" align="right"><template #default="scope"><MoneyText :value="scope.row.amount" /></template></el-table-column>
                        <el-table-column label="费用" width="140" align="right"><template #default="scope"><MoneyText :value="scope.row.commission" /> / <MoneyText :value="scope.row.stampDuty" /> / <MoneyText :value="scope.row.transferFee" /></template></el-table-column>
                        <el-table-column label="成交时间" min-width="155"><template #default="scope">{{ scope.row.tradeDate }} {{ scope.row.tradeTime }}</template></el-table-column>
                        <el-table-column label="凭证 / Entry ID" min-width="220"><template #default="scope"><span>{{ scope.row.voucherNo || '--' }}</span><div class="entry-id">{{ scope.row.entryId || '--' }}</div></template></el-table-column>
                      </el-table>
                    </div>
                  </template>
                </el-table-column>
                <el-table-column label="委托 ID" min-width="220"><template #default="{ row }"><span class="entry-id">{{ row.orderId }}</span></template></el-table-column>
                <el-table-column label="标的" min-width="130"><template #default="{ row }"><strong class="table-primary">{{ row.name }}</strong><div class="entry-id">{{ row.code }}</div></template></el-table-column>
                <el-table-column label="方向 / 类型" width="120"><template #default="{ row }">{{ row.side }} / {{ row.orderType }}</template></el-table-column>
                <el-table-column label="委托 / 已成数量" width="140" align="right"><template #default="{ row }">{{ row.qty || '--' }} / {{ row.filledQty || '--' }}</template></el-table-column>
                <el-table-column label="成交均价" width="105" align="right"><template #default="{ row }">{{ row.avgFillPrice || '--' }}</template></el-table-column>
                <el-table-column label="状态" width="120"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
                <el-table-column label="执行口径" min-width="145"><template #default="{ row }">{{ row.executionPolicy || 'LEGACY' }}<div class="cell-subtitle">{{ row.signalDate || row.tradeDate }}</div></template></el-table-column>
                <el-table-column label="成交" width="80" align="right"><template #default="{ row }">{{ row.fills.length }}</template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane label="T+1 只读预览 / PREVIEW" name="preview">
              <form class="filter-bar preview-toolbar" @submit.prevent="loadPreview"><label class="filter-field"><span>NEXT TRADING DATE</span><el-date-picker v-model="previewDate" value-format="YYYY-MM-DD" :clearable="false" :disabled="calendarState.loading.value" style="width: 170px" data-testid="preview-date" /></label><el-button native-type="submit" type="primary" :disabled="!previewDate || !!calendarState.error.value" :loading="previewState.loading.value">生成只读预览</el-button><span class="calendar-source">来源 /market/calendar · {{ calendarState.data.value?.signalDate || '--' }} → {{ previewDate || '--' }}</span></form>
              <div v-if="calendarState.error.value" class="notice notice--danger preview-error">{{ calendarState.error.value }}</div>
              <DataState :loading="previewState.loading.value" :error="previewState.error.value" :empty="!previewState.loading.value && !previewState.error.value && !previewState.data.value" empty-text="选择真实交易日生成 T+1 预览" @retry="loadPreview">
                <template v-if="previewState.data.value">
                  <div class="metric-grid preview-metrics" data-testid="decision-preview"><MetricCard label="OPEN GAP" code="缺口" :value="formatPercent(previewState.data.value.summary.openGapPct)" /><MetricCard label="OPEN NET RETURN" code="开盘" :value="formatPercent(previewState.data.value.summary.avgHypoNetReturnOpen)" /><MetricCard label="CLOSE NET RETURN" code="收盘" :value="formatPercent(previewState.data.value.summary.avgHypoNetReturnClose)" /><MetricCard label="RISK SIGNALS" code="止损 / 止盈" :value="`${previewState.data.value.summary.openStopCount + previewState.data.value.summary.intradayStopCount} / ${previewState.data.value.summary.takeProfitCount}`" /></div>
                  <div class="notice preview-notice">{{ previewState.data.value.feeModel }} · 行情完整性 {{ previewState.data.value.summary.allBarsAvailable ? '完整' : '存在缺口' }}</div>
                  <el-table :data="previewState.data.value.items"><el-table-column label="标的" min-width="140"><template #default="{ row }"><strong class="table-primary">{{ row.name }}</strong><div class="entry-id">{{ row.code }}</div></template></el-table-column><el-table-column prop="plannedQty" label="数量" width="90" align="right" /><el-table-column prop="referencePrice" label="参考价" width="100" align="right" /><el-table-column label="行情可用" width="100"><template #default="{ row }"><StatusTag :status="row.available ? 'PASS' : 'FAIL'" /></template></el-table-column><el-table-column label="开盘缺口" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.openGapPct) }}</template></el-table-column><el-table-column label="开盘费后收益" min-width="130" align="right"><template #default="{ row }">{{ formatPercent(row.hypoNetReturnOpen) }}</template></el-table-column><el-table-column label="收盘费后收益" min-width="130" align="right"><template #default="{ row }">{{ formatPercent(row.hypoNetReturnClose) }}</template></el-table-column><el-table-column label="止损 / 止盈标记" min-width="190"><template #default="{ row }"><div class="signal-tags"><StatusTag v-if="row.openStopTriggered" status="OPEN STOP" /><StatusTag v-if="row.intradayStopTouched" status="INTRADAY STOP" /><StatusTag v-if="row.takeProfitTouched" status="TAKE PROFIT" /><span v-if="!row.openStopTriggered && !row.intradayStopTouched && !row.takeProfitTouched">--</span></div></template></el-table-column></el-table>
                </template>
              </DataState>
            </el-tab-pane>
            <el-tab-pane :label="`复盘报告 / ${evidence.detail.review ? 'CLOSED' : 'EMPTY'}`" name="review"><div v-if="evidence.detail.legacy && evidence.detail.review" class="notice notice--warning" data-testid="legacy-review-note">这是 PHASE3-06 前保留的历史复盘，只作旧数据查阅，不证明 decisionId 显式执行链已闭环。</div><ReviewReport :review="evidence.detail.review" :decision-status="decision.status" /></el-tab-pane>
          </el-tabs>
        </NovaPanel>
      </template>
    </DataState>
  </div>
</template>

<style scoped>
.decision-identity { display: grid; grid-template-columns: minmax(320px, 1.05fr) minmax(0, 1.4fr); padding: 26px 30px; background: linear-gradient(110deg, rgba(var(--accent-primary-rgb), .07), transparent 55%), var(--surface-panel); gap: 30px; }
.decision-identity__main h2 { margin: 10px 0; color: var(--accent-primary); font-family: var(--font-mono); font-size: clamp(18px, 2vw, 26px); font-weight: 400; overflow-wrap: anywhere; }
.decision-identity__main p { margin: 0; color: var(--text-secondary); font-size: 11px; }
.decision-identity__grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 16px 24px; }
.decision-identity__grid > div { display: flex; flex-direction: column; gap: 6px; }
.decision-identity__grid span { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; }
.decision-identity__grid strong { color: var(--text-secondary); font-family: var(--font-mono); font-size: 11px; font-weight: 400; }
.decision-metrics { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.decision-metrics :deep(.metric-value) { font-size: 25px; }
.evidence-workspace :deep(.panel-body) { padding-top: 8px; }
.evidence-tabs :deep(.el-tab-pane) { padding: 14px 2px 4px; }
.overview-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin-bottom: 20px; gap: 16px; }
.input-card { padding: 20px; background: var(--surface-glass); border: 1px solid var(--border-subtle); border-radius: 8px; }
.input-card__head { display: flex; align-items: center; justify-content: space-between; }
.input-card h3 { margin: 14px 0 6px; font-size: 19px; font-weight: 400; }
.input-card p { min-height: 34px; color: var(--text-secondary); font-size: 11px; line-height: 1.6; }
.input-card dl { display: grid; grid-template-columns: repeat(4, 1fr); margin: 18px 0 0; padding-top: 15px; border-top: 1px solid var(--border-subtle); }
.input-card dl > div { display: flex; flex-direction: column; gap: 6px; }
.input-card dt { color: var(--text-muted); font-size: 9px; }
.input-card dd { margin: 0; color: var(--text-primary); font-family: var(--font-mono); font-size: 12px; }
.decision-descriptions { margin-bottom: 22px; }
.table-section-title { display: flex; align-items: center; justify-content: space-between; margin: 16px 0 10px; color: var(--text-primary); font-size: 13px; }
.table-section-title small { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
.table-primary { display: block; margin-bottom: 4px; color: var(--text-primary); font-weight: 500; }
.cell-subtitle { margin-top: 4px; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.execution-empty { margin-bottom: 16px; }
.fills-detail { padding: 12px 20px 18px 54px; background: var(--surface-input); }
.preview-toolbar { margin-bottom: 16px; }
.calendar-source { color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.preview-error { margin-bottom: 16px; }
.preview-metrics { margin-bottom: 16px; }
.preview-notice { margin-bottom: 16px; }
.signal-tags { display: flex; flex-wrap: wrap; gap: 5px; }
@media (max-width: 1200px) { .decision-metrics { grid-template-columns: repeat(3, 1fr); } .decision-identity { grid-template-columns: 1fr; } }
@media (max-width: 760px) { .overview-grid { grid-template-columns: 1fr; } }
</style>
