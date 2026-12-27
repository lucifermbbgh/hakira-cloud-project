<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getMarketDailyBars, getMarketInstruments } from '@/archive/domains/trade/api'
import { date, formatNumber, formatPercent, money } from '@/archive/domains/trade/format'
import type { MarketDailyBar, MarketDailyBars, MarketInstrument, PageResult } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeLineChart from '@/archive/domains/trade/components/TradeLineChart.vue'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradePager from '@/archive/domains/trade/components/TradePager.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

defineProps<ArchiveModuleProps>()
const instruments = ref<PageResult<MarketInstrument>>({ items: [], total: 0, page: 1, size: 8 })
const selectedCode = ref('')
const keyword = ref('')
const adjust = ref<'none' | 'qfq' | 'hfq'>('qfq')
const bars = ref<MarketDailyBars | null>(null)
const listLoading = ref(false)
const barsLoading = ref(false)
const listError = ref('')
const barsError = ref('')
let listSequence = 0
let barsSequence = 0

const selectedInstrument = computed(() => instruments.value.items.find((item) => item.code === selectedCode.value))
const selectedName = computed(() => bars.value?.name || selectedInstrument.value?.name || (selectedCode.value ? `标的 ${selectedCode.value}` : '行情研究档案'))
const latest = computed(() => bars.value?.items.at(-1))
const recentBars = computed(() => bars.value?.items.slice(-15).reverse() ?? [])
const changePercent = computed(() => {
  const item = latest.value
  if (!item?.close || !item.preClose) return null
  return (item.close - item.preClose) / item.preClose
})

const instrumentColumns: ArchiveRecordColumn<MarketInstrument>[] = [
  { key: 'name', label: '标的名称', width: '48%' },
  { key: 'assetType', label: '资产 / 板块', value: (row) => `${row.assetType || '--'} / ${row.board || '--'}` },
  { key: 'status', label: '状态' },
]

const barColumns: ArchiveRecordColumn<MarketDailyBar>[] = [
  { key: 'tradeDate', label: '交易日', value: (row) => date(row.tradeDate) },
  { key: 'open', label: '开盘', align: 'right', value: (row) => money(row.open) },
  { key: 'high', label: '最高', align: 'right', value: (row) => money(row.high) },
  { key: 'low', label: '最低', align: 'right', value: (row) => money(row.low) },
  { key: 'close', label: '收盘', align: 'right', value: (row) => money(row.close) },
  { key: 'volume', label: '成交量', align: 'right', value: (row) => formatNumber(row.volume, 0) },
  { key: 'tradeStatus', label: '交易状态' },
]

async function loadBars(): Promise<void> {
  if (!selectedCode.value) return
  const requestId = ++barsSequence
  barsLoading.value = true
  barsError.value = ''
  try {
    const result = await getMarketDailyBars({
      code: selectedCode.value, adjust: adjust.value,
      start: dayjs().subtract(180, 'day').format('YYYY-MM-DD'), end: dayjs().format('YYYY-MM-DD'),
    })
    if (requestId === barsSequence) bars.value = result
  } catch (reason) {
    if (requestId === barsSequence) barsError.value = getErrorMessage(reason)
  } finally {
    if (requestId === barsSequence) barsLoading.value = false
  }
}

async function loadInstruments(page = 1): Promise<void> {
  const requestId = ++listSequence
  listLoading.value = true
  listError.value = ''
  try {
    const result = await getMarketInstruments({ keyword: keyword.value.trim() || undefined, page, size: 8 })
    if (requestId !== listSequence) return
    instruments.value = result
    if (!selectedCode.value && result.items[0]) {
      selectedCode.value = result.items[0].code
      await loadBars()
    }
  } catch (reason) {
    if (requestId === listSequence) listError.value = getErrorMessage(reason)
  } finally {
    if (requestId === listSequence) listLoading.value = false
  }
}

function selectInstrument(instrument: MarketInstrument): void {
  if (instrument.code === selectedCode.value) return
  selectedCode.value = instrument.code
  bars.value = null
  void loadBars()
}

onMounted(() => { void loadInstruments() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" :title="selectedName" :kicker="`${entry.english} / MARKET DOSSIER`" description="从真实标的目录选择证券，阅读最近 180 个自然日范围内已归档的日线与交易摘要。">
    <template #actions>
      <label class="market-adjust">复权口径<select v-model="adjust" :disabled="!selectedCode || barsLoading" @change="loadBars"><option value="none">不复权</option><option value="qfq">前复权</option><option value="hfq">后复权</option></select></label>
    </template>

    <div class="market-layout">
      <TradeSection title="真实标的目录" eyebrow="INSTRUMENT REGISTER" :meta="`共 ${instruments.total.toLocaleString('zh-CN')} 个标的`">
        <form class="market-search" @submit.prevent="loadInstruments(1)"><input v-model="keyword" aria-label="检索标的" placeholder="输入代码或名称"><button type="submit" :disabled="listLoading">检索</button></form>
        <ArchiveDataState :loading="listLoading" :error="listError" :empty="!instruments.items.length" empty-text="当前条件下没有标的" @retry="loadInstruments(instruments.page)">
          <ArchiveRecordTable :rows="instruments.items" :columns="instrumentColumns" row-key="code" @row-click="selectInstrument">
            <template #cell-name="{ row }"><div class="market-instrument" :class="{ 'is-selected': row.code === selectedCode }"><strong>{{ row.name || `标的 ${row.code}` }}</strong><ArchiveTechnicalId label="代码" :value="row.code" /></div></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
          </ArchiveRecordTable>
          <TradePager :page="instruments.page" :size="instruments.size" :total="instruments.total" :loading="listLoading" @change="loadInstruments" />
        </ArchiveDataState>
      </TradeSection>

      <TradeSection :title="`${selectedName} · 近期日线`" eyebrow="DAILY PRICE ARCHIVE" :meta="selectedCode ? `${selectedCode} · ${adjust.toUpperCase()}` : '等待选择标的'">
        <ArchiveDataState :loading="barsLoading" :error="barsError" :empty="!selectedCode || !bars?.items.length" :empty-text="selectedCode ? '该标的在所选时间范围内没有日线数据' : '请从真实标的目录选择一个标的'" @retry="loadBars">
          <template v-if="bars && latest">
            <ArchiveMetricGrid>
              <ArchiveMetric label="最新收盘价" :value="money(latest.close)" :hint="date(latest.tradeDate)" code="CLOSE" />
              <ArchiveMetric label="当日涨跌" :value="formatPercent(changePercent)" :tone="Number(changePercent ?? 0) < 0 ? 'danger' : 'success'" :hint="`前收 ${money(latest.preClose)}`" code="CHANGE" />
              <ArchiveMetric label="当日成交额" :value="money(latest.amount)" :hint="`成交量 ${formatNumber(latest.volume, 0)}`" code="TURNOVER" />
              <ArchiveMetric label="换手率" :value="latest.turnoverRate === null ? '--' : `${latest.turnoverRate.toFixed(2)}%`" :hint="latest.tradeStatus" code="ACTIVITY" />
            </ArchiveMetricGrid>
            <div class="market-chart"><TradeLineChart :labels="bars.items.map((item) => date(item.tradeDate))" :series="[{ name: '收盘价', values: bars.items.map((item) => item.close), color: '#a56f35' }]" :aria-label="`${selectedName}近期收盘价走势`" /></div>
            <ArchiveDetailGrid v-if="selectedInstrument" :columns="3" :items="[
              { label: '上市日期', value: date(selectedInstrument.listDate) }, { label: '每手数量', value: formatNumber(selectedInstrument.lotSize, 0) },
              { label: '交收制度', value: `T+${selectedInstrument.tPlus}` }, { label: '最小变动价位', value: selectedInstrument.tickSize ?? '--' },
              { label: '市场', value: selectedInstrument.market || '--' }, { label: '标的代码', value: selectedInstrument.code, copy: true },
            ]" />
          </template>
        </ArchiveDataState>
      </TradeSection>
    </div>

    <TradeSection v-if="bars?.items.length" :title="`${selectedName} · 最近交易记录`" eyebrow="RECENT DAILY BARS" meta="展示查询结果中的最近 15 个交易日">
      <ArchiveRecordTable :rows="recentBars" :columns="barColumns" row-key="tradeDate">
        <template #cell-tradeStatus="{ row }"><ArchiveStatus :status="row.tradeStatus" /></template>
      </ArchiveRecordTable>
    </TradeSection>
  </TradeModuleFrame>
</template>

<style scoped>
.market-layout { display: grid; grid-template-columns: minmax(350px, .78fr) minmax(0, 1.35fr); align-items: start; gap: 22px; }
.market-adjust { display: flex; align-items: center; color: var(--archive-muted); font-size: 10px; gap: 9px; }
.market-adjust select { height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.market-search { display: grid; grid-template-columns: minmax(0, 1fr) auto; margin-bottom: 15px; }
.market-search input { min-width: 0; height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); font-size: 11px; }
.market-search button { padding: 0 15px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; }
.market-instrument { display: flex; align-items: flex-start; flex-direction: column; padding-left: 8px; border-left: 2px solid transparent; gap: 7px; }
.market-instrument.is-selected { border-left-color: var(--archive-accent); }
.market-instrument strong { font-size: 12px; font-weight: 500; }
.market-chart { padding: 22px 0; }
@media (max-width: 1100px) { .market-layout { grid-template-columns: 1fr; } }
</style>
