import type { PageResult } from '@/api/result'
import type { PortfolioSummary, RiskAlert } from '@/api/portfolio'
import type { TradeFill, TradeOrder, TradeOrderQuery } from '@/api/trade'

export type { PageResult, PortfolioSummary, RiskAlert, TradeFill, TradeOrder, TradeOrderQuery }

export interface TradeAccount {
  accountId: string
  name: string
  initialCash: string | null
  cashTotal: string | null
  cashAvailable: string | null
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

export interface DailyPnl {
  tradeDate: string
  realizedGross: string | null
  fees: string | null
  netPnl: string | null
}

export interface MarketInstrument {
  code: string
  name: string
  market: string
  board: string
  assetType: string
  listDate: string
  lotSize: number
  tickSize: number | null
  priceLimitPct: number | null
  status: string
  tPlus: number
}

export interface MarketDailyBar {
  tradeDate: string
  open: number | null
  high: number | null
  low: number | null
  close: number | null
  preClose: number | null
  volume: number | null
  amount: number | null
  turnoverRate: number | null
  tradeStatus: string
}

export interface MarketDailyBars {
  code: string
  name: string
  adjust: string
  items: MarketDailyBar[]
}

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

export interface StrategyRunDetail extends StrategyRun {
  params: Record<string, unknown>
  summary: Record<string, unknown>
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
  name: string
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
