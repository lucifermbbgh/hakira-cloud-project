<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getMarketInstruments, getStrategyDecisions, getStrategyEquity, getStrategyFills, getStrategyRun, getStrategyRuns } from '@/archive/domains/trade/api'
import { date, dateTime, decisionText, eventLabel, formatNumber, formatPercent, money, quantity, recordFacts, statusLabel, strategyFillHeadline, strategyName } from '@/archive/domains/trade/format'
import type { StrategyDecision, StrategyEquity, StrategyFill, StrategyRun, StrategyRunDetail } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeLineChart from '@/archive/domains/trade/components/TradeLineChart.vue'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

defineProps<ArchiveModuleProps>()
const runs = ref<StrategyRun[]>([])
const selectedRunId = ref('')
const run = ref<StrategyRunDetail | null>(null)
const equity = ref<StrategyEquity[]>([])
const fills = ref<StrategyFill[]>([])
const decisions = ref<StrategyDecision[]>([])
const loading = ref(false)
const error = ref('')
let sequence = 0

const pageTitle = computed(() => run.value ? strategyName(run.value) : '策略运行详情')
const selectedSummary = computed(() => runs.value.find((item) => item.runId === selectedRunId.value))
const parameterFacts = computed(() => recordFacts(run.value?.params ?? {}))
const signalFacts = computed(() => recordFacts(run.value?.latestSignal ?? {}))

const fillColumns: ArchiveRecordColumn<StrategyFill>[] = [
  { key: 'headline', label: '标的 · 方向 · 数量 × 价格 · 时间', width: '56%' },
  { key: 'amount', label: '成交金额', align: 'right', value: (row) => money(row.amount) },
  { key: 'totalFee', label: '交易费用', align: 'right', value: (row) => money(row.totalFee) },
]

const decisionColumns: ArchiveRecordColumn<StrategyDecision>[] = [
  { key: 'date', label: '决策日期', value: (row) => date(row.date), width: '16%' },
  { key: 'event', label: '规则事件', value: (row) => eventLabel(row.event), width: '20%' },
  { key: 'detail', label: '人类可读决策内容', value: (row) => decisionText(row) },
]

async function resolveFillNames(items: StrategyFill[]): Promise<StrategyFill[]> {
  const codes = [...new Set(items.map((item) => item.code).filter((code) => code && !items.find((fill) => fill.code === code)?.name))]
  const names = await Promise.all(codes.map(async (code) => {
    const result = await getMarketInstruments({ keyword: code, page: 1, size: 10 })
    return [code, result.items.find((item) => item.code === code)?.name ?? ''] as const
  }))
  const nameByCode = new Map(names)
  return items.map((item) => ({ ...item, name: item.name || nameByCode.get(item.code) || '' }))
}

async function loadDetail(): Promise<void> {
  if (!selectedRunId.value) return
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    const [detail, equityItems, fillItems, decisionItems] = await Promise.all([
      getStrategyRun(selectedRunId.value), getStrategyEquity(selectedRunId.value),
      getStrategyFills(selectedRunId.value), getStrategyDecisions(selectedRunId.value),
    ])
    if (requestId !== sequence) return
    const namedFillItems = await resolveFillNames(fillItems)
    if (requestId !== sequence) return
    run.value = detail
    equity.value = equityItems
    fills.value = namedFillItems
    decisions.value = decisionItems
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

async function loadRuns(): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    const items = await getStrategyRuns({ limit: 50 })
    if (requestId !== sequence) return
    runs.value = items
    selectedRunId.value = items[0]?.runId ?? ''
    run.value = null
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
  if (requestId === sequence && selectedRunId.value) await loadDetail()
}

onMounted(() => { void loadRuns() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" :title="pageTitle" :kicker="`${entry.english} / COMPLETE RUN EVIDENCE`" description="默认打开真实运行列表的第一条策略档案；净值、成交与决策均来自当前选中的同一次运行。">
    <template #actions>
      <label v-if="runs.length" class="run-picker">切换策略运行
        <select v-model="selectedRunId" :disabled="loading" @change="loadDetail">
          <option v-for="item in runs" :key="item.runId" :value="item.runId">{{ strategyName(item) }} · {{ date(item.windowEnd) }} · {{ statusLabel(item.mode) }}</option>
        </select>
      </label>
    </template>

    <ArchiveDataState :loading="loading" :error="error" :empty="!runs.length" empty-text="暂无策略运行，无法建立运行详情档案" @retry="loadRuns">
      <template v-if="run">
        <div class="run-identity"><div><ArchiveStatus :status="run.mode" :label="statusLabel(run.mode)" /><span>{{ date(run.windowStart) }} — {{ date(run.windowEnd) }} · {{ run.tradingDays }} 个交易日</span></div><ArchiveTechnicalId label="运行技术标识" :value="run.runId" /></div>
        <ArchiveMetricGrid>
          <ArchiveMetric label="期末权益" :value="money(run.finalEquity)" :hint="`初始资金 ${money(run.initialCash)}`" code="EQUITY" />
          <ArchiveMetric label="总收益 / 超额" :value="formatPercent(run.totalReturn)" :tone="run.totalReturn < 0 ? 'danger' : 'success'" :hint="`超额收益 ${formatPercent(run.excessReturn)}`" code="RETURN" />
          <ArchiveMetric label="最大回撤" :value="formatPercent(run.maxDrawdown)" tone="warning" :hint="`年化收益 ${formatPercent(run.annualizedReturn)}`" code="DRAWDOWN" />
          <ArchiveMetric label="夏普 / 卡玛" :value="formatNumber(run.sharpe, 2)" :hint="`卡玛比率 ${formatNumber(run.calmar, 2)}`" code="RISK ADJUSTED" />
        </ArchiveMetricGrid>

        <TradeSection :title="`${strategyName(run)} · 策略与基准净值`" eyebrow="EQUITY CURVE" :meta="`${equity.length} 个净值点 · 基准 ${run.benchmarkCode || '--'}`">
          <ArchiveDataState :empty="!equity.length" empty-text="本次运行没有净值序列">
            <TradeLineChart :labels="equity.map((item) => date(item.date))" :series="[
              { name: '策略净值', values: equity.map((item) => item.strategyNav), color: '#a56f35' },
              { name: '基准净值', values: equity.map((item) => item.benchmarkNav), color: '#4e6872' },
            ]" :aria-label="`${strategyName(run)}策略与基准净值走势`" />
            <ArchiveDetailGrid :columns="3" :items="[
              { label: '最新策略净值', value: formatNumber(equity.at(-1)?.strategyNav, 4) }, { label: '最新基准净值', value: formatNumber(equity.at(-1)?.benchmarkNav, 4) },
              { label: '最新权益', value: money(equity.at(-1)?.equity) }, { label: '最新现金', value: money(equity.at(-1)?.cash) },
              { label: '平均敞口', value: formatPercent(run.exposure) }, { label: '换手率', value: formatPercent(run.turnover) },
            ]" />
          </ArchiveDataState>
        </TradeSection>

        <TradeSection :title="`${strategyName(run)} · 成交明细`" eyebrow="STRATEGY FILLS" :meta="`${fills.length} 笔真实归档成交`">
          <ArchiveDataState :empty="!fills.length" empty-text="本次运行没有成交记录">
            <ArchiveRecordTable :rows="fills" :columns="fillColumns" row-key="fillId" expandable>
              <template #cell-headline="{ row }"><div class="run-fill"><strong>{{ strategyFillHeadline(row) }}</strong><ArchiveTechnicalId label="成交技术标识" :value="row.fillId" /></div></template>
              <template #detail="{ row }"><ArchiveDetailGrid :columns="3" :items="[
                { label: '成交数量', value: quantity(row.qty) }, { label: '成交价格', value: money(row.price) },
                { label: '成交金额', value: money(row.amount) }, { label: '交易费用', value: money(row.totalFee) },
                { label: '委托技术标识', value: row.orderId, copy: true }, { label: '成交技术标识', value: row.fillId, copy: true },
              ]" /></template>
            </ArchiveRecordTable>
          </ArchiveDataState>
        </TradeSection>

        <TradeSection :title="`${strategyName(run)} · 决策明细`" eyebrow="DECISION TIMELINE" :meta="`${decisions.length} 条规则事件`">
          <ArchiveDataState :empty="!decisions.length" empty-text="本次运行没有策略决策记录">
            <ArchiveRecordTable :rows="decisions" :columns="decisionColumns" />
          </ArchiveDataState>
        </TradeSection>

        <div class="run-context-grid">
          <TradeSection title="策略参数" eyebrow="RUN PARAMETERS" :meta="selectedSummary ? `${selectedSummary.closedTrades} 笔已闭环交易` : ''">
            <ArchiveDataState :empty="!parameterFacts.length" empty-text="本次运行未提供标量参数"><ArchiveDetailGrid :items="parameterFacts" /></ArchiveDataState>
          </TradeSection>
          <TradeSection title="最新策略信号" eyebrow="LATEST SIGNAL" :meta="`记录于 ${dateTime(run.createdAt)}`">
            <ArchiveDataState :empty="!signalFacts.length" empty-text="本次运行未提供可展示的最新信号"><ArchiveDetailGrid :items="signalFacts" /></ArchiveDataState>
          </TradeSection>
        </div>
      </template>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.run-picker { display: flex; align-items: center; color: var(--archive-muted); font-size: 10px; gap: 9px; }
.run-picker select { width: min(430px, 48vw); height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.run-identity { display: flex; align-items: center; justify-content: space-between; padding: 13px 15px; background: var(--archive-paper-deep); border: 1px solid var(--archive-line); gap: 15px; }
.run-identity > div { display: flex; align-items: center; flex-wrap: wrap; color: var(--archive-muted); font-size: 10px; gap: 12px; }
.run-fill { display: flex; align-items: flex-start; flex-direction: column; gap: 8px; }
.run-fill strong { font-size: 12px; font-weight: 500; line-height: 1.7; }
.run-context-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: start; gap: 22px; }
@media (max-width: 900px) { .run-context-grid { grid-template-columns: 1fr; } }
@media (max-width: 720px) { .run-picker { align-items: flex-start; flex-direction: column; } .run-picker select { width: min(360px, 76vw); } .run-identity { align-items: flex-start; flex-direction: column; } }
</style>
