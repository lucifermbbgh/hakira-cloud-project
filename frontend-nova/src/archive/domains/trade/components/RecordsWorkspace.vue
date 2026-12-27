<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getTradeFills, getTradeOrders } from '@/archive/domains/trade/api'
import { date, dateTime, fillHeadline, money, orderAmount, orderHeadline, quantity, statusLabel } from '@/archive/domains/trade/format'
import type { PageResult, TradeFill, TradeOrder } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradePager from '@/archive/domains/trade/components/TradePager.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

const props = defineProps<ArchiveModuleProps>()
const isOrders = computed(() => props.entry.id === 'trade-orders')
const orders = ref<PageResult<TradeOrder>>({ items: [], total: 0, page: 1, size: 12 })
const fills = ref<PageResult<TradeFill>>({ items: [], total: 0, page: 1, size: 12 })
const page = ref(1)
const size = 12
const loading = ref(false)
const error = ref('')
const filters = reactive({ code: '', side: '', fromDate: '', toDate: '' })
let sequence = 0

const orderColumns: ArchiveRecordColumn<TradeOrder>[] = [
  { key: 'headline', label: '标的 · 买卖 · 数量 · 状态 · 金额', width: '48%' },
  { key: 'tradeDate', label: '委托日期', value: (row) => date(row.tradeDate) },
  { key: 'progress', label: '已成交 / 委托数量', align: 'right', value: (row) => `${quantity(row.filledQty)} / ${quantity(row.qty)}` },
  { key: 'createTime', label: '记录时间', value: (row) => dateTime(row.createTime) },
]

const fillColumns: ArchiveRecordColumn<TradeFill>[] = [
  { key: 'headline', label: '标的 · 方向 · 数量 × 价格 · 时间', width: '54%' },
  { key: 'amount', label: '成交金额', align: 'right', value: (row) => money(row.amount) },
  { key: 'commission', label: '佣金', align: 'right', value: (row) => money(row.commission) },
  { key: 'voucherNo', label: '关联凭证', value: (row) => row.voucherNo || '--' },
]

const total = computed(() => isOrders.value ? orders.value.total : fills.value.total)
const resultPage = computed(() => isOrders.value ? orders.value.page : fills.value.page)
const resultSize = computed(() => isOrders.value ? orders.value.size : fills.value.size)
const empty = computed(() => isOrders.value ? !orders.value.items.length : !fills.value.items.length)

async function load(targetPage = page.value): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  page.value = targetPage
  const params = {
    page: targetPage, size,
    code: filters.code.trim() || undefined, side: filters.side || undefined,
    fromDate: filters.fromDate || undefined, toDate: filters.toDate || undefined,
  }
  try {
    if (isOrders.value) orders.value = await getTradeOrders(params)
    else fills.value = await getTradeFills(params)
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

function search(): Promise<void> { return load(1) }
onMounted(() => { void load(1) })
</script>

<template>
  <TradeModuleFrame
    :module-id="entry.id"
    :title="isOrders ? '委托与执行档案' : '真实成交档案'"
    :kicker="`${entry.english} / EXECUTION REGISTER`"
    :description="isOrders ? '按服务端真实分页阅读委托，主记录以标的、方向、数量、状态与金额表达。' : '按服务端真实分页阅读成交，主记录以标的、方向、数量、成交价格与时间表达。'"
  >
    <TradeSection :title="isOrders ? '委托检索' : '成交检索'" eyebrow="SERVER-SIDE QUERY" meta="筛选条件直接提交至真实查询接口">
      <form class="record-filters" @submit.prevent="search">
        <label>标的代码<input v-model="filters.code" placeholder="例如 600000" maxlength="24"></label>
        <label>交易方向<select v-model="filters.side"><option value="">全部方向</option><option value="BUY">买入</option><option value="SELL">卖出</option></select></label>
        <label>开始日期<input v-model="filters.fromDate" type="date"></label>
        <label>结束日期<input v-model="filters.toDate" type="date"></label>
        <button type="submit" :disabled="loading">{{ loading ? '读取中…' : '查询档案' }}</button>
      </form>
    </TradeSection>

    <ArchiveDataState :loading="loading" :error="error" :empty="empty" :empty-text="isOrders ? '当前条件下没有委托记录' : '当前条件下没有成交记录'" @retry="load()">
      <TradeSection
        :title="isOrders ? '委托执行记录' : '成交执行记录'"
        :eyebrow="isOrders ? 'ORDER DOSSIERS' : 'FILL DOSSIERS'"
        :meta="`本页 ${isOrders ? orders.items.length : fills.items.length} 条 · 共 ${total} 条`"
      >
        <ArchiveRecordTable v-if="isOrders" :rows="orders.items" :columns="orderColumns" row-key="orderId" expandable>
          <template #cell-headline="{ row }">
            <div class="record-headline"><strong>{{ orderHeadline(row) }}</strong><ArchiveStatus :status="row.status" /><ArchiveTechnicalId label="委托技术标识" :value="row.orderId" /></div>
          </template>
          <template #detail="{ row }">
            <ArchiveDetailGrid :columns="3" :items="[
              { label: '委托金额', value: money(orderAmount(row)) }, { label: '累计成交金额', value: money(row.filledAmount) },
              { label: '委托价格', value: money(row.price) }, { label: '成交均价', value: money(row.avgFillPrice) },
              { label: '剩余数量', value: quantity(row.remainingQty) },
              { label: '委托方式', value: statusLabel(row.orderType) }, { label: '有效期限', value: statusLabel(row.tif) },
              { label: '执行策略', value: row.executionPolicy || '--' }, { label: '信号日期', value: date(row.signalDate) },
              { label: '拒绝原因', value: row.rejectReason || '无' }, { label: '策略来源', value: row.strategy || row.source || '--' },
              { label: '账户技术标识', value: row.accountId, copy: true }, { label: '委托技术标识', value: row.orderId, copy: true },
            ]" />
          </template>
        </ArchiveRecordTable>

        <ArchiveRecordTable v-else :rows="fills.items" :columns="fillColumns" row-key="fillId" expandable>
          <template #cell-headline="{ row }">
            <div class="record-headline"><strong>{{ fillHeadline(row) }}</strong><ArchiveTechnicalId label="成交技术标识" :value="row.fillId" /></div>
          </template>
          <template #detail="{ row }">
            <ArchiveDetailGrid :columns="3" :items="[
              { label: '成交数量', value: quantity(row.qty) }, { label: '成交价格', value: money(row.price) },
              { label: '成交金额', value: money(row.amount) }, { label: '佣金', value: money(row.commission) },
              { label: '印花税', value: money(row.stampDuty) }, { label: '过户费', value: money(row.transferFee) },
              { label: '成本基础', value: money(row.costBasis) }, { label: '成交时间', value: dateTime(`${row.tradeDate} ${row.tradeTime}`.trim()) },
              { label: '会计凭证', value: row.voucherNo || '--' }, { label: '账户技术标识', value: row.accountId, copy: true },
              { label: '委托技术标识', value: row.orderId, copy: true }, { label: '成交技术标识', value: row.fillId, copy: true },
            ]" />
          </template>
        </ArchiveRecordTable>
        <TradePager :page="resultPage" :size="resultSize" :total="total" :loading="loading" @change="load" />
      </TradeSection>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.record-filters { display: grid; grid-template-columns: 1.1fr .8fr 1fr 1fr auto; align-items: end; gap: 12px; }
.record-filters label { display: flex; min-width: 0; flex-direction: column; color: var(--archive-muted); font-size: 9px; gap: 7px; }
.record-filters input, .record-filters select { width: 100%; min-width: 0; height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.record-filters button { height: 38px; padding: 0 18px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; white-space: nowrap; }
.record-filters button:hover:not(:disabled) { background: var(--archive-accent); }
.record-filters button:disabled { cursor: wait; opacity: .55; }
.record-headline { display: flex; align-items: flex-start; flex-direction: column; gap: 8px; }
.record-headline strong { color: var(--archive-ink); font-size: 12px; font-weight: 500; line-height: 1.7; overflow-wrap: anywhere; }
@media (max-width: 1050px) { .record-filters { grid-template-columns: repeat(2, minmax(0, 1fr)); } .record-filters button { width: 100%; } }
@media (max-width: 560px) { .record-filters { grid-template-columns: 1fr; } }
</style>
