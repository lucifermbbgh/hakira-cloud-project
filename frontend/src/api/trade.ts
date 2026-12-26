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
  accountId: string
  code: string
  name: string
  quantity: string | null
  qtyAvailable: string | null
  costPrice: string | null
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
    accountId: readString(record, 'accountId', 'account_id'),
    code: readString(record, 'code', 'instrumentCode', 'instrument_code'),
    name: readString(record, 'name', 'instrumentName', 'instrument_name'),
    quantity: readAmount(record, 'quantity', 'qtyTotal', 'qty_total'),
    qtyAvailable: readAmount(record, 'qtyAvailable', 'qty_available'),
    costPrice: readAmount(record, 'costPrice', 'cost_price'),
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

export async function getTradePositions(accountId?: string): Promise<TradePosition[]> {
  const data = await request<unknown>({ url: '/trade/positions', method: 'GET', params: { accountId } })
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
  entryId?: string
  voucherNo?: string
}

export interface TradeOrderQuery {
  page?: number
  size?: number
  accountId?: string
  status?: string
  code?: string
  side?: string
  source?: string
  fromDate?: string
  toDate?: string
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
  portfolioId: string
  executionPolicy: string
  signalDate: string
  createdBy: string
  rejectReason: string
  createTime: string
  updatedAt: string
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

export async function getDailyPnl(fromDate?: string, toDate?: string, accountId?: string): Promise<DailyPnl[]> {
  const data = await request<unknown>({ url: '/trade/pnl/daily', method: 'GET', params: { fromDate, toDate, accountId } })
  return expectRecordArray(data, '每日盈亏').map((record) => ({
    tradeDate: readString(record, 'tradeDate', 'trade_date'),
    realizedGross: readAmount(record, 'realizedGross', 'realized_gross'),
    fees: readAmount(record, 'fees'),
    netPnl: readAmount(record, 'netPnl', 'net_pnl'),
  }))
}

function toFill(record: UnknownRecord): TradeFill {
  return {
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
    entryId: readString(record, 'entryId', 'entry_id'),
    voucherNo: readString(record, 'voucherNo', 'voucher_no'),
  }
}

export async function getTradeFills(params: TradeFillQuery = {}): Promise<PageResult<TradeFill>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/fills', method: 'GET', params: { ...params, page, size } })
  return toPage(data, '成交流水', toFill, page, size)
}

function toOrder(record: UnknownRecord): TradeOrder {
  return {
    orderId: readString(record, 'orderId', 'order_id'),
    accountId: readString(record, 'accountId', 'account_id'),
    code: readString(record, 'code'),
    name: readString(record, 'name'),
    side: readString(record, 'side'),
    orderType: readString(record, 'orderType', 'order_type'),
    price: readAmount(record, 'price'),
    qty: readAmount(record, 'qty'),
    filledQty: readAmount(record, 'filledQty', 'filled_qty'),
    filledAmount: readAmount(record, 'filledAmount', 'filled_amount'),
    avgFillPrice: readAmount(record, 'avgFillPrice', 'avg_fill_price'),
    remainingQty: readAmount(record, 'remainingQty', 'remaining_qty'),
    status: readString(record, 'status'),
    tradeDate: readString(record, 'tradeDate', 'trade_date'),
    tif: readString(record, 'tif'),
    source: readString(record, 'source'),
    strategy: readString(record, 'strategy'),
    portfolioId: readString(record, 'portfolioId', 'portfolio_id'),
    executionPolicy: readString(record, 'executionPolicy', 'execution_policy'),
    signalDate: readString(record, 'signalDate', 'signal_date'),
    createdBy: readString(record, 'createdBy', 'created_by'),
    rejectReason: readString(record, 'rejectReason', 'reject_reason'),
    createTime: readString(record, 'createTime', 'create_time'),
    updatedAt: readString(record, 'updatedAt', 'updated_at'),
  }
}

function toOrderDetail(value: unknown): TradeOrderDetail {
  const record = expectRecord(value, '委托详情')
  return {
    ...toOrder(record),
    fills: expectRecordArray(readField(record, 'fills') ?? [], '委托成交明细').map(toFill),
  }
}

export async function getTradeOrders(params: TradeOrderQuery = {}): Promise<PageResult<TradeOrder>> {
  const page = params.page ?? 1
  const size = params.size ?? 20
  const data = await request<unknown>({ url: '/trade/orders', method: 'GET', params: { ...params, page, size } })
  return toPage(data, '委托流水', toOrder, page, size)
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

export interface OrderCreatePayload {
  accountId: string
  code: string
  side: 'BUY' | 'SELL'
  qty: number
  orderType: 'MARKET' | 'LIMIT'
  price?: number
  tif: 'GTC' | 'DAY'
  tradeDate?: string
  portfolioId?: string
  strategy?: string
  executionPolicy?: 'NEXT_OPEN'
  signalDate?: string
}

export interface OrderEditPayload {
  price?: number
  qty?: number
}

export interface TradeOrderDetail extends TradeOrder {
  fills: TradeFill[]
}

export interface TradeExecutionItem {
  orderId: string
  fillId: string
  code: string
  side: string
  qty: string | null
  fillQty: string | null
  fillPrice: string | null
  remainingQty: string | null
  amount: string | null
  status: string
  reason: string
  entryId: string
  voucherNo: string
}

export interface TradeExecutionResult {
  tradeDate: string
  accountId: string
  participationRate: string | null
  scanned: number
  filledCount: number
  rejectedCount: number
  skippedCount: number
  expiredCount: number
  filled: TradeExecutionItem[]
  rejected: TradeExecutionItem[]
  skipped: TradeExecutionItem[]
  expired: TradeExecutionItem[]
}

export async function createTradeOrder(payload: OrderCreatePayload): Promise<TradeOrderDetail> {
  return toOrderDetail(await request<unknown>({ url: '/trade/orders', method: 'POST', data: payload }))
}

export function updateTradeOrder(orderId: string, payload: OrderEditPayload): Promise<unknown> {
  return request({ url: `/trade/orders/${encodeURIComponent(orderId)}`, method: 'PATCH', data: payload })
}

export function cancelTradeOrder(orderId: string): Promise<unknown> {
  return request({ url: `/trade/orders/${encodeURIComponent(orderId)}/cancel`, method: 'POST' })
}

export async function getTradeOrderDetail(orderId: string): Promise<TradeOrderDetail> {
  return toOrderDetail(await request<unknown>({ url: `/trade/orders/${encodeURIComponent(orderId)}`, method: 'GET' }))
}

function toExecutionItem(record: UnknownRecord): TradeExecutionItem {
  return {
    orderId: readString(record, 'orderId'),
    fillId: readString(record, 'fillId'),
    code: readString(record, 'code'),
    side: readString(record, 'side'),
    qty: readAmount(record, 'qty'),
    fillQty: readAmount(record, 'fillQty'),
    fillPrice: readAmount(record, 'fillPrice'),
    remainingQty: readAmount(record, 'remainingQty', 'remaining_qty'),
    amount: readAmount(record, 'amount'),
    status: readString(record, 'status'),
    reason: readString(record, 'reason', 'rejectReason', 'reject_reason'),
    entryId: readString(record, 'entryId', 'entry_id'),
    voucherNo: readString(record, 'voucherNo', 'voucher_no'),
  }
}

function toExecutionResult(value: unknown): TradeExecutionResult {
  const record = expectRecord(value, '撮合执行结果')
  const filled = expectRecordArray(readField(record, 'filled') ?? [], '成交结果').map(toExecutionItem)
  const rejected = expectRecordArray(readField(record, 'rejected') ?? [], '拒绝结果').map(toExecutionItem)
  const skipped = expectRecordArray(readField(record, 'skipped') ?? [], '跳过结果').map(toExecutionItem)
  const expired = expectRecordArray(readField(record, 'expired') ?? [], '过期结果').map(toExecutionItem)
  return {
    tradeDate: readString(record, 'tradeDate'),
    accountId: readString(record, 'accountId'),
    participationRate: readAmount(record, 'participationRate'),
    scanned: Number(readField(record, 'scanned') ?? 0),
    filledCount: Number(readField(record, 'filledCount') ?? filled.length),
    rejectedCount: Number(readField(record, 'rejectedCount') ?? rejected.length),
    skippedCount: Number(readField(record, 'skippedCount') ?? skipped.length),
    expiredCount: Number(readField(record, 'expiredCount') ?? expired.length),
    filled, rejected, skipped, expired,
  }
}

export async function executeTradeOrders(payload: { tradeDate: string; accountId?: string; participationRate: number }): Promise<TradeExecutionResult> {
  return toExecutionResult(await request<unknown>({ url: '/trade/orders/execute', method: 'POST', params: payload }))
}

export function unlockTradePositions(payload: { tradeDate: string; accountId?: string }): Promise<unknown> {
  return request({ url: '/trade/positions/unlock', method: 'POST', params: payload })
}

export function createTradeAccount(payload: { accountId: string; name: string; initialCash: string }): Promise<unknown> {
  return request({ url: '/trade/accounts', method: 'POST', data: payload })
}
