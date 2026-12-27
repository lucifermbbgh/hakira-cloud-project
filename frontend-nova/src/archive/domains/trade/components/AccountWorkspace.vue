<script setup lang="ts">
import Decimal from 'decimal.js'
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn, ArchiveTone } from '@/archive/contracts'
import { getDailyPnl, getTradeAccount, getTradeAccounts, getTradePositions, getTradeReconcile } from '@/archive/domains/trade/api'
import { date, formatNumber, money, quantity } from '@/archive/domains/trade/format'
import type { DailyPnl, TradeAccount, TradeAccountOverview, TradePosition, TradeReconcile } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeLineChart from '@/archive/domains/trade/components/TradeLineChart.vue'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

const props = defineProps<ArchiveModuleProps>()
const accounts = ref<TradeAccount[]>([])
const selectedAccountId = ref('')
const overview = ref<TradeAccountOverview | null>(null)
const positions = ref<TradePosition[]>([])
const reconcile = ref<TradeReconcile | null>(null)
const dailyPnl = ref<DailyPnl[]>([])
const loading = ref(false)
const error = ref('')
let sequence = 0

const mode = computed(() => props.entry.id === 'trade-positions' ? 'positions' : props.entry.id === 'trade-reconcile' ? 'reconcile' : 'dashboard')
const selectedAccount = computed(() => accounts.value.find((account) => account.accountId === selectedAccountId.value))
const pageTitle = computed(() => selectedAccount.value?.name || (mode.value === 'positions' ? '账户持仓与估值' : mode.value === 'reconcile' ? '账户每日对账' : '交易账户总览'))
const pageDescription = computed(() => selectedAccount.value ? `${props.entry.description}。当前账户：${selectedAccount.value.name}` : props.entry.description)
const positionValue = computed(() => positions.value.reduce((sum, item) => sum.plus(item.marketValue ?? 0), new Decimal(0)).toFixed(2))
const positionPnl = computed(() => positions.value.reduce((sum, item) => sum.plus(item.unrealizedPnl ?? 0), new Decimal(0)).toFixed(2))

const positionColumns: ArchiveRecordColumn<TradePosition>[] = [
  { key: 'name', label: '标的与持仓', width: '32%' },
  { key: 'quantity', label: '总数量 / 可用', align: 'right', value: (row) => `${quantity(row.quantity)} / ${quantity(row.qtyAvailable)}` },
  { key: 'costPrice', label: '成本价', align: 'right', value: (row) => money(row.costPrice) },
  { key: 'marketValue', label: '市值', align: 'right', value: (row) => money(row.marketValue) },
  { key: 'unrealizedPnl', label: '浮动盈亏', align: 'right', value: (row) => money(row.unrealizedPnl) },
]

const reconcileDetails = computed(() => reconcile.value ? [
  { label: '账户现金', value: money(reconcile.value.cashAccount) }, { label: '账簿现金', value: money(reconcile.value.cashLedger) },
  { label: '持仓成本', value: money(reconcile.value.positionCost) }, { label: '账簿成本', value: money(reconcile.value.costLedger) },
  { label: '账户已实现盈亏', value: money(reconcile.value.realizedPnl) }, { label: '账簿已实现盈亏', value: money(reconcile.value.pnlLedger) },
] : [])

function differenceTone(value: string | null): ArchiveTone {
  return value !== null && new Decimal(value).isZero() ? 'success' : 'danger'
}

async function loadAccount(): Promise<void> {
  if (!selectedAccountId.value) return
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    if (mode.value === 'dashboard') {
      const [account, accountPositions, accountReconcile, pnl] = await Promise.all([
        getTradeAccount(selectedAccountId.value), getTradePositions(selectedAccountId.value),
        getTradeReconcile(selectedAccountId.value), getDailyPnl(selectedAccountId.value),
      ])
      if (requestId !== sequence) return
      overview.value = account
      positions.value = accountPositions
      reconcile.value = accountReconcile
      dailyPnl.value = pnl
    } else if (mode.value === 'positions') {
      const accountPositions = await getTradePositions(selectedAccountId.value)
      if (requestId !== sequence) return
      positions.value = accountPositions
    } else {
      const accountReconcile = await getTradeReconcile(selectedAccountId.value)
      if (requestId !== sequence) return
      reconcile.value = accountReconcile
    }
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

async function load(): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  try {
    const items = await getTradeAccounts()
    if (requestId !== sequence) return
    accounts.value = items
    if (!items.some((item) => item.accountId === selectedAccountId.value)) selectedAccountId.value = items[0]?.accountId ?? ''
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
  if (requestId === sequence && selectedAccountId.value) await loadAccount()
}

onMounted(() => { void load() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" :title="pageTitle" :kicker="`${entry.english} / EXECUTION`" :description="pageDescription">
    <template #actions>
      <label v-if="accounts.length" class="account-picker">交易账户
        <select v-model="selectedAccountId" :disabled="loading" aria-label="切换交易账户" @change="loadAccount">
          <option v-for="account in accounts" :key="account.accountId" :value="account.accountId">{{ account.name }}（{{ account.accountId }}）</option>
        </select>
      </label>
    </template>

    <ArchiveDataState :loading="loading" :error="error" :empty="!accounts.length" empty-text="尚未建立交易账户档案" @retry="load">
      <template v-if="mode === 'dashboard' && overview && reconcile">
        <ArchiveMetricGrid>
          <ArchiveMetric label="账户总权益" :value="money(overview.totalEquity)" :hint="`初始资金 ${money(overview.initialCash)}`" code="EQUITY" />
          <ArchiveMetric label="可用现金" :value="money(overview.cashAvailable)" :hint="`现金余额 ${money(overview.cash)}`" code="CASH" />
          <ArchiveMetric label="持仓市值" :value="money(overview.marketValue)" :hint="`${overview.positionCount} 个真实持仓标的`" code="MARKET VALUE" />
          <ArchiveMetric label="浮动盈亏" :value="money(overview.unrealizedPnl)" :tone="Number(overview.unrealizedPnl ?? 0) < 0 ? 'danger' : 'success'" hint="按最新可得估值计算" code="UNREALIZED" />
        </ArchiveMetricGrid>

        <div class="account-dashboard-grid">
          <TradeSection title="当前持仓" eyebrow="POSITION REGISTER" :meta="`${positions.length} 个标的 · ${selectedAccount?.name}`">
            <ArchiveDataState :empty="!positions.length" empty-text="该账户当前没有持仓">
              <ArchiveRecordTable :rows="positions" :columns="positionColumns" row-key="code">
                <template #cell-name="{ row }"><div class="instrument-cell"><strong>{{ row.name || `标的 ${row.code}` }}</strong><ArchiveTechnicalId label="标的代码" :value="row.code" /></div></template>
              </ArchiveRecordTable>
            </ArchiveDataState>
          </TradeSection>
          <TradeSection title="每日净盈亏" eyebrow="REALIZED PNL" :meta="`${dailyPnl.length} 个交易日`">
            <ArchiveDataState :empty="!dailyPnl.length" empty-text="该账户暂无每日盈亏记录">
              <TradeLineChart :labels="dailyPnl.map((item) => date(item.tradeDate))" :series="[{ name: '每日已实现净盈亏', values: dailyPnl.map((item) => item.netPnl === null ? null : Number(item.netPnl)), color: '#a56f35' }]" aria-label="每日已实现净盈亏趋势" />
              <div class="pnl-latest"><span>最近记录 {{ date(dailyPnl.at(-1)?.tradeDate) }}</span><strong>{{ money(dailyPnl.at(-1)?.netPnl) }}</strong></div>
            </ArchiveDataState>
          </TradeSection>
        </div>

        <TradeSection title="账户与账簿核对" eyebrow="DAILY RECONCILIATION" meta="差额为 0.00 表示该项一致">
          <ArchiveMetricGrid :columns="3">
            <ArchiveMetric label="现金差额" :value="money(reconcile.diffCash)" :tone="differenceTone(reconcile.diffCash)" />
            <ArchiveMetric label="成本差额" :value="money(reconcile.diffCost)" :tone="differenceTone(reconcile.diffCost)" />
            <ArchiveMetric label="盈亏差额" :value="money(reconcile.diffPnl)" :tone="differenceTone(reconcile.diffPnl)" />
          </ArchiveMetricGrid>
        </TradeSection>
      </template>

      <template v-else-if="mode === 'positions'">
        <ArchiveMetricGrid :columns="3">
          <ArchiveMetric label="持仓标的" :value="formatNumber(positions.length, 0)" :hint="selectedAccount?.name" code="INSTRUMENTS" />
          <ArchiveMetric label="持仓总市值" :value="money(positionValue)" hint="按当前接口估值汇总" code="MARKET VALUE" />
          <ArchiveMetric label="浮动盈亏合计" :value="money(positionPnl)" :tone="Number(positionPnl) < 0 ? 'danger' : 'success'" code="UNREALIZED" />
        </ArchiveMetricGrid>
        <TradeSection title="标的持仓明细" eyebrow="POSITION & VALUATION" meta="数量口径：总持仓 / T+1 可用">
          <ArchiveDataState :empty="!positions.length" empty-text="该账户当前没有持仓">
            <ArchiveRecordTable :rows="positions" :columns="positionColumns" row-key="code" expandable>
              <template #cell-name="{ row }"><div class="instrument-cell"><strong>{{ row.name || `标的 ${row.code}` }}</strong><ArchiveTechnicalId label="标的代码" :value="row.code" /></div></template>
              <template #detail="{ row }"><ArchiveDetailGrid :items="[{ label: '持仓成本金额', value: money(row.costAmount) }, { label: '当前市值', value: money(row.marketValue) }, { label: '成本价格', value: money(row.costPrice) }, { label: '浮动盈亏', value: money(row.unrealizedPnl) }, { label: '账户技术标识', value: row.accountId, copy: true }]" /></template>
            </ArchiveRecordTable>
          </ArchiveDataState>
        </TradeSection>
      </template>

      <template v-else-if="reconcile">
        <ArchiveMetricGrid :columns="3">
          <ArchiveMetric label="现金差额" :value="money(reconcile.diffCash)" :tone="differenceTone(reconcile.diffCash)" hint="账户现金 − 账簿现金" />
          <ArchiveMetric label="持仓成本差额" :value="money(reconcile.diffCost)" :tone="differenceTone(reconcile.diffCost)" hint="持仓成本 − 账簿成本" />
          <ArchiveMetric label="已实现盈亏差额" :value="money(reconcile.diffPnl)" :tone="differenceTone(reconcile.diffPnl)" hint="账户盈亏 − 账簿盈亏" />
        </ArchiveMetricGrid>
        <TradeSection :title="`${selectedAccount?.name || '交易账户'} · 对账口径`" eyebrow="ACCOUNT VS LEDGER" meta="所有金额均来自真实对账接口">
          <ArchiveDetailGrid :items="reconcileDetails" :columns="3" />
          <div class="reconcile-account"><ArchiveTechnicalId label="账户技术标识" :value="reconcile.accountId" /></div>
        </TradeSection>
        <TradeSection title="纳入对账的持仓" eyebrow="RECONCILED POSITIONS" :meta="`${reconcile.positions.length} 个标的`">
          <ArchiveDataState :empty="!reconcile.positions.length" empty-text="本次对账没有持仓记录">
            <ArchiveRecordTable :rows="reconcile.positions" :columns="positionColumns" row-key="code">
              <template #cell-name="{ row }"><div class="instrument-cell"><strong>{{ row.name || `标的 ${row.code}` }}</strong><ArchiveTechnicalId label="标的代码" :value="row.code" /></div></template>
            </ArchiveRecordTable>
          </ArchiveDataState>
        </TradeSection>
      </template>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.account-picker { display: flex; align-items: center; color: var(--archive-muted); font-size: 10px; gap: 9px; }
.account-picker select { min-width: 230px; height: 38px; padding: 0 32px 0 11px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.account-dashboard-grid { display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(340px, .85fr); gap: 22px; }
.instrument-cell { display: flex; align-items: flex-start; flex-direction: column; gap: 8px; }
.instrument-cell strong { color: var(--archive-ink); font-size: 12px; font-weight: 500; }
.pnl-latest { display: flex; align-items: center; justify-content: space-between; padding-top: 14px; color: var(--archive-muted); border-top: 1px solid var(--archive-line); font-size: 10px; }
.pnl-latest strong { color: var(--archive-ink); font-family: var(--archive-mono); font-size: 15px; font-weight: 400; }
.reconcile-account { margin-top: 13px; }
@media (max-width: 1100px) { .account-dashboard-grid { grid-template-columns: 1fr; } }
@media (max-width: 720px) { .account-picker { align-items: flex-start; flex-direction: column; } .account-picker select { min-width: min(280px, 75vw); } }
</style>
