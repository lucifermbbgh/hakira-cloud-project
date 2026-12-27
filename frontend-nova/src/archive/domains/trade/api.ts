import { request } from '@/api/http'
import { getPortfolios, getRiskAlerts } from '@/api/portfolio'
import { expectRecord, expectRecordArray, readAmount, readField, readNumber, readOptionalNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'
import { getTradeFills, getTradeOrders } from '@/api/trade'
import type {
  DailyPnl, MarketDailyBars, MarketInstrument, PageResult, StrategyDecision, StrategyEquity,
  StrategyFill, StrategyRun, StrategyRunDetail, TradeAccount, TradeAccountOverview, TradeOpsLog,
  TradeOpsOverview, TradePosition, TradeReconcile,
} from '@/archive/domains/trade/model'

export { getPortfolios, getRiskAlerts, getTradeFills, getTradeOrders }

function numberValue(record: UnknownRecord, ...keys: string[]): number {
  return Number(readField(record, ...keys) ?? 0) || 0
}

function optionalNumber(record: UnknownRecord, ...keys: string[]): number | null {
  return readOptionalNumber(record, ...keys) ?? null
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

function toOpsLog(record: UnknownRecord): TradeOpsLog {
  return {
    id: readString(record, 'id'), occurredAt: readString(record, 'occurredAt'),
    operator: readString(record, 'operator'), action: readString(record, 'action'),
    entityType: readString(record, 'entityType'), entityId: readString(record, 'entityId'),
    detail: readString(record, 'detail'),
  }
}

function toRun(value: unknown): StrategyRun {
  const record = expectRecord(value, '策略运行')
  const summary = expectRecord(readField(record, 'summary') ?? {}, '策略汇总')
  const window = expectRecord(readField(record, 'window') ?? {}, '策略窗口')
  const signal = readField(record, 'latestSignal')
  return {
    runId: readString(record, 'runId', 'run_id'),
    strategy: readString(record, 'strategy'), label: readString(record, 'label'),
    mode: readString(record, 'mode'),
    windowStart: readString(record, 'windowStart', 'window_start') || readString(window, 'start'),
    windowEnd: readString(record, 'windowEnd', 'window_end') || readString(window, 'end'),
    tradingDays: numberValue(record, 'tradingDays', 'trading_days') || numberValue(window, 'trading_days'),
    benchmarkCode: readString(record, 'benchmarkCode', 'benchmark_code') || readString(summary, 'benchmark_code'),
    initialCash: readAmount(record, 'initialCash', 'initial_cash') ?? readAmount(summary, 'initial_cash'),
    finalEquity: readAmount(record, 'finalEquity', 'final_equity') ?? readAmount(summary, 'final_equity'),
    totalReturn: numberValue(record, 'totalReturn', 'total_return') || numberValue(summary, 'total_return'),
    annualizedReturn: numberValue(record, 'annualizedReturn', 'annualized_return') || numberValue(summary, 'annualized_return'),
    benchmarkReturn: numberValue(record, 'benchmarkReturn', 'benchmark_return') || numberValue(summary, 'benchmark_total_return'),
    excessReturn: numberValue(record, 'excessReturn', 'excess_return') || numberValue(summary, 'excess_return'),
    maxDrawdown: numberValue(record, 'maxDrawdown', 'max_drawdown') || numberValue(summary, 'max_drawdown'),
    sharpe: numberValue(record, 'sharpe') || numberValue(summary, 'sharpe'),
    calmar: numberValue(record, 'calmar') || numberValue(summary, 'calmar'),
    exposure: numberValue(record, 'exposure') || numberValue(summary, 'exposure'),
    turnover: numberValue(record, 'turnover') || numberValue(summary, 'turnover'),
    feesTotal: readAmount(record, 'feesTotal', 'fees_total') ?? readAmount(summary, 'fees_total'),
    fills: numberValue(record, 'fills') || numberValue(summary, 'fills'),
    closedTrades: numberValue(record, 'closedTrades', 'closed_trades') || numberValue(summary, 'closed_trades'),
    winRate: numberValue(record, 'winRate', 'win_rate') || numberValue(summary, 'win_rate'),
    profitFactor: numberValue(record, 'profitFactor', 'profit_factor') || numberValue(summary, 'profit_factor'),
    latestSignal: signal && typeof signal === 'object' && !Array.isArray(signal) ? signal as Record<string, unknown> : null,
    createdAt: readString(record, 'createdAt', 'created_at'),
  }
}

export async function getTradeAccounts(): Promise<TradeAccount[]> {
  const data = await request<unknown>({ url: '/trade/accounts', method: 'GET' })
  return expectRecordArray(data, '账户列表').map(toAccount)
}

export async function getTradeAccount(accountId: string): Promise<TradeAccountOverview> {
  const record = expectRecord(await request<unknown>({ url: '/trade/account', method: 'GET', params: { accountId } }), '账户总览')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    initialCash: readAmount(record, 'initialCash', 'initial_cash'), cash: readAmount(record, 'cash'),
    cashAvailable: readAmount(record, 'cashAvailable', 'cash_available'),
    positionCost: readAmount(record, 'positionCost', 'position_cost'),
    marketValue: readAmount(record, 'marketValue', 'market_value'),
    unrealizedPnl: readAmount(record, 'unrealizedPnl', 'unrealized_pnl'),
    totalEquity: readAmount(record, 'totalEquity', 'total_equity'),
    positionCount: numberValue(record, 'positionCount', 'position_count'),
  }
}

export async function getTradePositions(accountId: string): Promise<TradePosition[]> {
  const data = await request<unknown>({ url: '/trade/positions', method: 'GET', params: { accountId } })
  return expectRecordArray(data, '持仓列表').map(toPosition)
}

export async function getTradeReconcile(accountId: string): Promise<TradeReconcile> {
  const record = expectRecord(await request<unknown>({ url: '/trade/reconcile', method: 'GET', params: { accountId } }), '对账结果')
  return {
    accountId: readString(record, 'accountId', 'account_id'),
    cashAccount: readAmount(record, 'cashAccount', 'cash_account'), cashLedger: readAmount(record, 'cashLedger', 'cash_ledger'),
    diffCash: readAmount(record, 'diffCash', 'diff_cash'), positionCost: readAmount(record, 'positionCost', 'position_cost'),
    costLedger: readAmount(record, 'costLedger', 'cost_ledger'), diffCost: readAmount(record, 'diffCost', 'diff_cost'),
    realizedPnl: readAmount(record, 'realizedPnl', 'realized_pnl'), pnlLedger: readAmount(record, 'pnlLedger', 'pnl_ledger'),
    diffPnl: readAmount(record, 'diffPnl', 'diff_pnl'),
    positions: expectRecordArray(readField(record, 'positions') ?? [], '对账持仓').map(toPosition),
  }
}

export async function getDailyPnl(accountId: string): Promise<DailyPnl[]> {
  const data = await request<unknown>({ url: '/trade/pnl/daily', method: 'GET', params: { accountId } })
  return expectRecordArray(data, '每日盈亏').map((record) => ({
    tradeDate: readString(record, 'tradeDate', 'trade_date'), realizedGross: readAmount(record, 'realizedGross', 'realized_gross'),
    fees: readAmount(record, 'fees'), netPnl: readAmount(record, 'netPnl', 'net_pnl'),
  }))
}

export async function getMarketInstruments(params: { keyword?: string; page?: number; size?: number } = {}): Promise<PageResult<MarketInstrument>> {
  const page = params.page ?? 1
  const size = params.size ?? 12
  const data = await request<unknown>({ url: '/market/instruments', method: 'GET', params: { ...params, page, size } })
  const record = expectRecord(data, '标的目录')
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], '标的目录').map((item) => ({
      code: readString(item, 'code'), name: readString(item, 'name'), market: readString(item, 'market'),
      board: readString(item, 'board'), assetType: readString(item, 'assetType'), listDate: readString(item, 'listDate'),
      lotSize: readNumber(item, 'lotSize'), tickSize: optionalNumber(item, 'tickSize'),
      priceLimitPct: optionalNumber(item, 'priceLimitPct'), status: readString(item, 'status'), tPlus: readNumber(item, 'tPlus'),
    })),
    total: readNumber(record, 'total'), page: readNumber(record, 'page') || page, size: readNumber(record, 'size') || size,
  }
}

export async function getMarketDailyBars(params: { code: string; start: string; end: string; adjust: 'none' | 'qfq' | 'hfq' }): Promise<MarketDailyBars> {
  const record = expectRecord(await request<unknown>({ url: '/market/bars/daily', method: 'GET', params }), '日线行情')
  return {
    code: readString(record, 'code'), name: readString(record, 'name'), adjust: readString(record, 'adjust'),
    items: expectRecordArray(readField(record, 'items') ?? [], '日线行情').map((item) => ({
      tradeDate: readString(item, 'tradeDate'), open: optionalNumber(item, 'open'), high: optionalNumber(item, 'high'),
      low: optionalNumber(item, 'low'), close: optionalNumber(item, 'close'), preClose: optionalNumber(item, 'preClose'),
      volume: optionalNumber(item, 'volume'), amount: optionalNumber(item, 'amount'),
      turnoverRate: optionalNumber(item, 'turnoverRate'), tradeStatus: readString(item, 'tradeStatus'),
    })),
  }
}

export async function getStrategyRuns(params: { strategy?: string; mode?: string; limit?: number } = {}): Promise<StrategyRun[]> {
  const data = await request<unknown>({ url: '/trade/strategy/runs', method: 'GET', params: { ...params, limit: params.limit ?? 50 } })
  return expectRecordArray(data, '策略运行').map(toRun)
}

export async function getStrategyRun(runId: string): Promise<StrategyRunDetail> {
  const record = expectRecord(await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}`, method: 'GET' }), '策略详情')
  return {
    ...toRun(record), params: expectRecord(readField(record, 'params') ?? {}, '策略参数'),
    summary: expectRecord(readField(record, 'summary') ?? {}, '策略汇总'),
  }
}

export async function getStrategyEquity(runId: string): Promise<StrategyEquity[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/equity`, method: 'GET' })
  return expectRecordArray(data, '策略净值').map((record) => ({
    date: readString(record, 'date'), equity: readAmount(record, 'equity'), cash: readAmount(record, 'cash'),
    strategyNav: numberValue(record, 'strategyNav'), benchmarkNav: numberValue(record, 'benchmarkNav'),
    benchmarkClose: readAmount(record, 'benchmarkClose'), exposure: numberValue(record, 'exposure'),
  }))
}

export async function getStrategyFills(runId: string): Promise<StrategyFill[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/fills`, method: 'GET' })
  return expectRecordArray(data, '策略成交').map((record) => ({
    fillId: readString(record, 'fillId'), orderId: readString(record, 'orderId'), tradeDate: readString(record, 'tradeDate'),
    time: readString(record, 'time'), code: readString(record, 'code'), name: readString(record, 'name', 'instrumentName'),
    side: readString(record, 'side'), price: readAmount(record, 'price'), qty: readAmount(record, 'qty'),
    amount: readAmount(record, 'amount'), totalFee: readAmount(record, 'totalFee'),
  }))
}

export async function getStrategyDecisions(runId: string): Promise<StrategyDecision[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/decisions`, method: 'GET' })
  return expectRecordArray(data, '策略决策').map((record) => ({
    date: readString(record, 'date'), event: readString(record, 'event'), detail: readField(record, 'detail'),
  }))
}

export async function getTradeOpsOverview(): Promise<TradeOpsOverview> {
  const record = expectRecord(await request<unknown>({ url: '/trade/ops/overview', method: 'GET' }), '交易运营概览')
  const statuses = expectRecord(readField(record, 'ordersByStatus') ?? {}, '委托状态统计')
  const ordersByStatus: Record<string, number> = {}
  Object.entries(statuses).forEach(([key, value]) => { ordersByStatus[key] = Number(value) || 0 })
  return {
    generatedAt: readString(record, 'generatedAt'), ordersByStatus, orderTotal: numberValue(record, 'orderTotal'),
    fills: numberValue(record, 'fills'), lastFillDate: readString(record, 'lastFillDate'), accounts: numberValue(record, 'accounts'),
    strategyRuns: numberValue(record, 'strategyRuns'), openRiskAlerts: numberValue(record, 'openRiskAlerts'),
    recentOps: expectRecordArray(readField(record, 'recentOps') ?? [], '最近交易操作').map(toOpsLog),
  }
}

export async function getTradeOpsLogs(params: { action?: string; limit?: number } = {}): Promise<TradeOpsLog[]> {
  const data = await request<unknown>({ url: '/trade/ops/logs', method: 'GET', params: { ...params, limit: params.limit ?? 100 } })
  return expectRecordArray(data, '交易操作日志').map(toOpsLog)
}
