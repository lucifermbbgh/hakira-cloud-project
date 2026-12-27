import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readAmount, readField, readNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface TradeFill {
  fillId: string
  orderId: string
  accountId: string
  code: string
  name: string
  side: string
  price: string | null
  qty: string | null
  amount: string | null
  commission: string | null
  stampDuty: string | null
  transferFee: string | null
  costBasis: string | null
  tradeDate: string
  tradeTime: string
  entryId: string
  voucherNo: string
}

export interface TradeOrder {
  orderId: string
  accountId: string
  code: string
  name: string
  side: string
  orderType: string
  price: string | null
  qty: string | null
  filledQty: string | null
  filledAmount: string | null
  avgFillPrice: string | null
  remainingQty: string | null
  status: string
  tradeDate: string
  tif: string
  source: string
  strategy: string
  decisionId: string | null
  portfolioId: string
  executionPolicy: string
  signalDate: string
  createdBy: string
  rejectReason: string
  createTime: string
  updatedAt: string
}

export interface TradeOrderDetail extends TradeOrder {
  fills: TradeFill[]
}

export interface TradeOrderQuery {
  page?: number
  size?: number
  accountId?: string
  status?: string
  code?: string
  side?: string
  source?: string
  decisionId?: string
  fromDate?: string
  toDate?: string
}

export function toTradeFill(record: UnknownRecord): TradeFill {
  return {
    fillId: readString(record, 'fillId', 'fill_id'), orderId: readString(record, 'orderId', 'order_id'),
    accountId: readString(record, 'accountId', 'account_id'), code: readString(record, 'code'),
    name: readString(record, 'name', 'instrumentName', 'instrument_name'), side: readString(record, 'side'),
    price: readAmount(record, 'price'), qty: readAmount(record, 'qty'), amount: readAmount(record, 'amount'),
    commission: readAmount(record, 'commission'), stampDuty: readAmount(record, 'stampDuty', 'stamp_duty'),
    transferFee: readAmount(record, 'transferFee', 'transfer_fee'), costBasis: readAmount(record, 'costBasis', 'cost_basis'),
    tradeDate: readString(record, 'tradeDate', 'trade_date'), tradeTime: readString(record, 'tradeTime', 'trade_time'),
    entryId: readString(record, 'entryId', 'entry_id'), voucherNo: readString(record, 'voucherNo', 'voucher_no'),
  }
}

function readNullableString(record: UnknownRecord, ...keys: string[]): string | null {
  const value = readField(record, ...keys)
  return value === undefined || value === '' ? null : String(value)
}

export function toTradeOrder(record: UnknownRecord): TradeOrder {
  return {
    orderId: readString(record, 'orderId', 'order_id'), accountId: readString(record, 'accountId', 'account_id'),
    code: readString(record, 'code'), name: readString(record, 'name'), side: readString(record, 'side'),
    orderType: readString(record, 'orderType', 'order_type'), price: readAmount(record, 'price'), qty: readAmount(record, 'qty'),
    filledQty: readAmount(record, 'filledQty', 'filled_qty'), filledAmount: readAmount(record, 'filledAmount', 'filled_amount'),
    avgFillPrice: readAmount(record, 'avgFillPrice', 'avg_fill_price'), remainingQty: readAmount(record, 'remainingQty', 'remaining_qty'),
    status: readString(record, 'status'), tradeDate: readString(record, 'tradeDate', 'trade_date'),
    tif: readString(record, 'tif'), source: readString(record, 'source'), strategy: readString(record, 'strategy'),
    decisionId: readNullableString(record, 'decisionId', 'decision_id'),
    portfolioId: readString(record, 'portfolioId', 'portfolio_id'), executionPolicy: readString(record, 'executionPolicy', 'execution_policy'),
    signalDate: readString(record, 'signalDate', 'signal_date'), createdBy: readString(record, 'createdBy', 'created_by'),
    rejectReason: readString(record, 'rejectReason', 'reject_reason'), createTime: readString(record, 'createTime', 'create_time'),
    updatedAt: readString(record, 'updatedAt', 'updated_at'),
  }
}

export function toTradeOrderDetail(value: unknown): TradeOrderDetail {
  const record = expectRecord(value, '委托详情')
  return {
    ...toTradeOrder(record),
    fills: expectRecordArray(readField(record, 'fills') ?? [], '委托成交明细').map(toTradeFill),
  }
}

function toPage<T>(data: unknown, label: string, mapItem: (record: UnknownRecord) => T, page: number, size: number): PageResult<T> {
  const record = expectRecord(data, label)
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], label).map(mapItem),
    total: readNumber(record, 'total'), page: readNumber(record, 'page') || page, size: readNumber(record, 'size') || size,
  }
}

export async function getTradeOrders(params: TradeOrderQuery = {}): Promise<PageResult<TradeOrder>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/orders', method: 'GET', params: { ...params, page, size } })
  return toPage(data, '委托流水', toTradeOrder, page, size)
}

export async function getTradeOrderDetail(orderId: string): Promise<TradeOrderDetail> {
  const data = await request<unknown>({ url: `/trade/orders/${encodeURIComponent(orderId)}`, method: 'GET' })
  return toTradeOrderDetail(data)
}

export async function getTradeFills(params: { page?: number; size?: number; code?: string; side?: string; fromDate?: string; toDate?: string } = {}): Promise<PageResult<TradeFill>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/fills', method: 'GET', params: { ...params, page, size } })
  return toPage(data, '成交流水', toTradeFill, page, size)
}
