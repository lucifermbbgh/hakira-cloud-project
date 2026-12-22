import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readAmount, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface StrategyRun {
  runId: string
  strategy: string
  label: string
  mode: string
  windowStart: string
  windowEnd: string
  tradingDays: number
  benchmarkCode: string
  initialCash: string | null
  finalEquity: string | null
  totalReturn: number
  annualizedReturn: number
  benchmarkReturn: number
  excessReturn: number
  maxDrawdown: number
  sharpe: number
  calmar: number
  exposure: number
  turnover: number
  feesTotal: string | null
  fills: number
  closedTrades: number
  winRate: number
  profitFactor: number
  latestSignal: Record<string, unknown> | null
  createdAt: string
}

export interface StrategyEquity {
  date: string
  equity: string | null
  cash: string | null
  strategyNav: number
  benchmarkNav: number
  benchmarkClose: string | null
  exposure: number
}

export interface StrategyFill {
  fillId: string
  orderId: string
  tradeDate: string
  time: string
  code: string
  side: string
  price: string | null
  qty: string | null
  amount: string | null
  totalFee: string | null
}

export interface StrategyDecision {
  date: string
  event: string
  detail: unknown
}

export interface StrategyRunDetail extends StrategyRun {
  params: Record<string, unknown>
  summary: Record<string, unknown>
}

function numberValue(record: UnknownRecord, ...keys: string[]): number {
  return Number(readField(record, ...keys) ?? 0)
}

function toRun(value: unknown): StrategyRun {
  const record = expectRecord(value, '策略运行')
  const summary = expectRecord(readField(record, 'summary') ?? {}, '策略汇总')
  const window = expectRecord(readField(record, 'window') ?? {}, '策略窗口')
  const signal = readField(record, 'latestSignal')
  return {
    runId: readString(record, 'runId', 'run_id'),
    strategy: readString(record, 'strategy'),
    label: readString(record, 'label'),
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

export async function getStrategyRuns(params: { strategy?: string; mode?: string; limit?: number } = {}): Promise<StrategyRun[]> {
  const data = await request<unknown>({ url: '/trade/strategy/runs', method: 'GET', params: { ...params, limit: params.limit ?? 20 } })
  return expectRecordArray(data, '策略运行').map(toRun)
}

export async function getStrategyRun(runId: string): Promise<StrategyRunDetail> {
  const record = expectRecord(await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}`, method: 'GET' }), '策略详情')
  return {
    ...toRun(record),
    params: expectRecord(readField(record, 'params') ?? {}, '策略参数'),
    summary: expectRecord(readField(record, 'summary') ?? {}, '策略汇总'),
  }
}

export async function getStrategyEquity(runId: string): Promise<StrategyEquity[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/equity`, method: 'GET' })
  return expectRecordArray(data, '策略净值').map((record) => ({
    date: readString(record, 'date'),
    equity: readAmount(record, 'equity'),
    cash: readAmount(record, 'cash'),
    strategyNav: numberValue(record, 'strategyNav'),
    benchmarkNav: numberValue(record, 'benchmarkNav'),
    benchmarkClose: readAmount(record, 'benchmarkClose'),
    exposure: numberValue(record, 'exposure'),
  }))
}

export async function getStrategyFills(runId: string): Promise<StrategyFill[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/fills`, method: 'GET' })
  return expectRecordArray(data, '策略成交').map((record) => ({
    fillId: readString(record, 'fillId'), orderId: readString(record, 'orderId'), tradeDate: readString(record, 'tradeDate'),
    time: readString(record, 'time'), code: readString(record, 'code'), side: readString(record, 'side'),
    price: readAmount(record, 'price'), qty: readAmount(record, 'qty'), amount: readAmount(record, 'amount'), totalFee: readAmount(record, 'totalFee'),
  }))
}

export async function getStrategyDecisions(runId: string): Promise<StrategyDecision[]> {
  const data = await request<unknown>({ url: `/trade/strategy/runs/${encodeURIComponent(runId)}/decisions`, method: 'GET' })
  return expectRecordArray(data, '策略决策').map((record) => ({ date: readString(record, 'date'), event: readString(record, 'event'), detail: readField(record, 'detail') }))
}

export interface TradeOpsLog {
  id: string
  occurredAt: string
  operator: string
  action: string
  entityType: string
  entityId: string
  detail: string
}

export interface TradeOpsOverview {
  generatedAt: string
  ordersByStatus: Record<string, number>
  orderTotal: number
  fills: number
  lastFillDate: string
  accounts: number
  strategyRuns: number
  openRiskAlerts: number
  recentOps: TradeOpsLog[]
}

function toOpsLog(record: UnknownRecord): TradeOpsLog {
  return {
    id: readString(record, 'id'), occurredAt: readString(record, 'occurredAt'), operator: readString(record, 'operator'),
    action: readString(record, 'action'), entityType: readString(record, 'entityType'), entityId: readString(record, 'entityId'), detail: readString(record, 'detail'),
  }
}

export async function getTradeOpsLogs(params: { action?: string; limit?: number } = {}): Promise<TradeOpsLog[]> {
  const data = await request<unknown>({ url: '/trade/ops/logs', method: 'GET', params: { ...params, limit: params.limit ?? 50 } })
  return expectRecordArray(data, '交易操作日志').map(toOpsLog)
}

export async function getTradeOpsOverview(): Promise<TradeOpsOverview> {
  const record = expectRecord(await request<unknown>({ url: '/trade/ops/overview', method: 'GET' }), '交易运营概览')
  const statusRecord = expectRecord(readField(record, 'ordersByStatus') ?? {}, '委托状态统计')
  const ordersByStatus: Record<string, number> = {}
  Object.entries(statusRecord).forEach(([key, value]) => { ordersByStatus[key] = Number(value) })
  return {
    generatedAt: readString(record, 'generatedAt'), ordersByStatus, orderTotal: numberValue(record, 'orderTotal'),
    fills: numberValue(record, 'fills'), lastFillDate: readString(record, 'lastFillDate'), accounts: numberValue(record, 'accounts'),
    strategyRuns: numberValue(record, 'strategyRuns'), openRiskAlerts: numberValue(record, 'openRiskAlerts'),
    recentOps: expectRecordArray(readField(record, 'recentOps') ?? [], '最近交易操作').map(toOpsLog),
  }
}
