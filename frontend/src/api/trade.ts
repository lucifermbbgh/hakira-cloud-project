import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readAmount, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface TradeAccount {
  accountId: string
  name: string
  initialCash: string | null
  cashTotal: string | null
  cashAvailable: string | null
}

export interface TradePosition {
  code: string
  name: string
  quantity: string | null
  costAmount: string | null
  marketValue: string | null
  unrealizedPnl: string | null
}

export interface TradeReconcile {
  accountId: string
  cashAccount: string | null
  cashLedger: string | null
  diffCash: string | null
  positionCost: string | null
  costLedger: string | null
  diffCost: string | null
  realizedPnl: string | null
  pnlLedger: string | null
  diffPnl: string | null
  positions: TradePosition[]
}

function toAccount(record: UnknownRecord): TradeAccount {
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    name: readString(record, 'name', 'accountName', 'account_name'),
    initialCash: readAmount(record, 'initialCash', 'initial_cash'),
    cashTotal: readAmount(record, 'cashTotal', 'cash_total'),
    cashAvailable: readAmount(record, 'cashAvailable', 'cash_available'),
  }
}

function toPosition(record: UnknownRecord): TradePosition {
  return {
    code: readString(record, 'code', 'instrumentCode', 'instrument_code'),
    name: readString(record, 'name', 'instrumentName', 'instrument_name'),
    quantity: readAmount(record, 'quantity', 'qtyTotal', 'qty_total'),
    costAmount: readAmount(record, 'costAmount', 'cost_amount'),
    marketValue: readAmount(record, 'marketValue', 'market_value'),
    unrealizedPnl: readAmount(record, 'unrealizedPnl', 'unrealized_pnl'),
  }
}

/** 这些接口的 OpenAPI 目前仅声明 Map<String, Object>，在运行时边界做适配。 */
export async function getTradeAccounts(): Promise<TradeAccount[]> {
  const data = await request<unknown>({ url: '/trade/accounts', method: 'GET' })
  return expectRecordArray(data, '账户列表').map(toAccount)
}

export async function getTradePositions(): Promise<TradePosition[]> {
  const data = await request<unknown>({ url: '/trade/positions', method: 'GET' })
  return expectRecordArray(data, '持仓列表').map(toPosition)
}

export async function getTradeReconcile(accountId?: string): Promise<TradeReconcile> {
  const data = await request<unknown>({
    url: '/trade/reconcile',
    method: 'GET',
    params: accountId ? { accountId } : undefined,
  })
  const record = expectRecord(data, '对账结果')
  const positionData = readField(record, 'positions')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    cashAccount: readAmount(record, 'cashAccount', 'cash_account'),
    cashLedger: readAmount(record, 'cashLedger', 'cash_ledger'),
    diffCash: readAmount(record, 'diffCash', 'diff_cash'),
    positionCost: readAmount(record, 'positionCost', 'position_cost'),
    costLedger: readAmount(record, 'costLedger', 'cost_ledger'),
    diffCost: readAmount(record, 'diffCost', 'diff_cost'),
    realizedPnl: readAmount(record, 'realizedPnl', 'realized_pnl'),
    pnlLedger: readAmount(record, 'pnlLedger', 'pnl_ledger'),
    diffPnl: readAmount(record, 'diffPnl', 'diff_pnl'),
    positions: Array.isArray(positionData)
      ? expectRecordArray(positionData, '对账持仓').map(toPosition)
      : [],
  }
}

export interface TradeAccountOverview {
  accountId: string
  initialCash: string | null
  cash: string | null
  cashAvailable: string | null
  positionCost: string | null
  marketValue: string | null
  unrealizedPnl: string | null
  totalEquity: string | null
  positionCount: number
}

export interface DailyPnl {
  tradeDate: string
  realizedGross: string | null
  fees: string | null
  netPnl: string | null
}

export interface TradeFillQuery {
  page?: number
  size?: number
  code?: string
  side?: string
  fromDate?: string
  toDate?: string
}

export interface TradeFill {
  fillId: string
  orderId: string
  accountId: string
  code: string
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
}

export interface TradeOrder {
  orderId: string
  accountId: string
  code: string
  side: string
  orderType: string
  qty: string | null
  filledQty: string | null
  status: string
  tradeDate: string
  createTime: string
}

export interface ReconcileDetailRow {
  code: string
  name: string
  quantity: string | null
  positionCost: string | null
  ledgerCost: string | null
  diff: string | null
  matched: boolean
}

export interface TradeReconcileDetail {
  accountId: string
  cashAccount: string | null
  cashLedger: string | null
  diffCash: string | null
  realizedPnl: string | null
  pnlLedger: string | null
  diffPnl: string | null
  allMatched: boolean
  rows: ReconcileDetailRow[]
}

export interface TradeInstrument {
  code: string
  name: string
}

function toPage<T>(data: unknown, label: string, mapItem: (record: UnknownRecord) => T, page: number, size: number): PageResult<T> {
  const record = expectRecord(data, label)
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], label).map(mapItem),
    total: Number(readField(record, 'total') ?? 0),
    page: Number(readField(record, 'page') ?? page),
    size: Number(readField(record, 'size') ?? size),
  }
}

export async function getTradeAccount(accountId?: string): Promise<TradeAccountOverview> {
  const record = expectRecord(await request<unknown>({ url: '/trade/account', method: 'GET', params: { accountId } }), '账户总览')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    initialCash: readAmount(record, 'initialCash', 'initial_cash'),
    cash: readAmount(record, 'cash'),
    cashAvailable: readAmount(record, 'cashAvailable', 'cash_available'),
    positionCost: readAmount(record, 'positionCost', 'position_cost'),
    marketValue: readAmount(record, 'marketValue', 'market_value'),
    unrealizedPnl: readAmount(record, 'unrealizedPnl', 'unrealized_pnl'),
    totalEquity: readAmount(record, 'totalEquity', 'total_equity'),
    positionCount: Number(readField(record, 'positionCount', 'position_count') ?? 0),
  }
}

export async function getDailyPnl(fromDate?: string, toDate?: string): Promise<DailyPnl[]> {
  const data = await request<unknown>({ url: '/trade/pnl/daily', method: 'GET', params: { fromDate, toDate } })
  return expectRecordArray(data, '每日盈亏').map((record) => ({
    tradeDate: readString(record, 'tradeDate', 'trade_date'),
    realizedGross: readAmount(record, 'realizedGross', 'realized_gross'),
    fees: readAmount(record, 'fees'),
    netPnl: readAmount(record, 'netPnl', 'net_pnl'),
  }))
}

export async function getTradeFills(params: TradeFillQuery = {}): Promise<PageResult<TradeFill>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/fills', method: 'GET', params: { ...params, page, size } })
  return toPage(data, '成交流水', (record) => ({
    fillId: readString(record, 'fillId', 'fill_id'),
    orderId: readString(record, 'orderId', 'order_id'),
    accountId: readString(record, 'accountId', 'account_id'),
    code: readString(record, 'code'),
    side: readString(record, 'side'),
    price: readAmount(record, 'price'),
    qty: readAmount(record, 'qty'),
    amount: readAmount(record, 'amount'),
    commission: readAmount(record, 'commission'),
    stampDuty: readAmount(record, 'stampDuty', 'stamp_duty'),
    transferFee: readAmount(record, 'transferFee', 'transfer_fee'),
    costBasis: readAmount(record, 'costBasis', 'cost_basis'),
    tradeDate: readString(record, 'tradeDate', 'trade_date'),
    tradeTime: readString(record, 'tradeTime', 'trade_time'),
  }), page, size)
}

export async function getTradeOrders(params: { page?: number; size?: number } = {}): Promise<PageResult<TradeOrder>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/orders', method: 'GET', params: { page, size } })
  return toPage(data, '委托流水', (record) => ({
    orderId: readString(record, 'orderId', 'order_id'),
    accountId: readString(record, 'accountId', 'account_id'),
    code: readString(record, 'code'),
    side: readString(record, 'side'),
    orderType: readString(record, 'orderType', 'order_type'),
    qty: readAmount(record, 'qty'),
    filledQty: readAmount(record, 'filledQty', 'filled_qty'),
    status: readString(record, 'status'),
    tradeDate: readString(record, 'tradeDate', 'trade_date'),
    createTime: readString(record, 'createTime', 'create_time'),
  }), page, size)
}

export async function getTradeReconcileDetail(accountId?: string): Promise<TradeReconcileDetail> {
  const record = expectRecord(await request<unknown>({ url: '/trade/reconcile/detail', method: 'GET', params: { accountId } }), '对账明细')
  const matched = readField(record, 'allMatched', 'all_matched')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    cashAccount: readAmount(record, 'cashAccount', 'cash_account'),
    cashLedger: readAmount(record, 'cashLedger', 'cash_ledger'),
    diffCash: readAmount(record, 'diffCash', 'diff_cash'),
    realizedPnl: readAmount(record, 'realizedPnl', 'realized_pnl'),
    pnlLedger: readAmount(record, 'pnlLedger', 'pnl_ledger'),
    diffPnl: readAmount(record, 'diffPnl', 'diff_pnl'),
    allMatched: matched === true || Number(matched) === 1,
    rows: expectRecordArray(readField(record, 'rows') ?? [], '对账明细行').map((row) => {
      const rowMatched = readField(row, 'matched')
      return {
        code: readString(row, 'code'),
        name: readString(row, 'name'),
        quantity: readAmount(row, 'quantity', 'qty'),
        positionCost: readAmount(row, 'positionCost', 'position_cost'),
        ledgerCost: readAmount(row, 'ledgerCost', 'ledger_cost'),
        diff: readAmount(row, 'diff'),
        matched: rowMatched === true || Number(rowMatched) === 1,
      }
    }),
  }
}

export async function getTradeInstruments(): Promise<TradeInstrument[]> {
  const data = await request<unknown>({ url: '/trade/instruments', method: 'GET' })
  return expectRecordArray(data, '标的字典').map((record) => ({
    code: readString(record, 'code', 'instrumentCode', 'instrument_code'),
    name: readString(record, 'name', 'instrumentName', 'instrument_name'),
  }))
}
