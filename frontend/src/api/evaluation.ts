import { request } from '@/api/http'
import type { NullableNumber } from '@/api/feedback'

export interface EvaluationMetrics {
  sampleDays: number
  twr: NullableNumber
  annualizedReturn: NullableNumber
  annualizedMeanReturn: NullableNumber
  annualizedVolatility: NullableNumber
  sharpeRatio: NullableNumber
  downsideDeviationAnnualized: NullableNumber
  sortinoRatio: NullableNumber
  maxDrawdown: NullableNumber
  maxDrawdownDurationDays: NullableNumber
  calmarRatio: NullableNumber
  benchmarkTwr: NullableNumber
  benchmarkAnnualizedReturn: NullableNumber
  benchmarkAnnualizedVolatility: NullableNumber
  excessReturn: NullableNumber
  annualizedExcessReturn: NullableNumber
  trackingErrorAnnualized: NullableNumber
  informationRatio: NullableNumber
}

export interface EvaluationDaily {
  date: string
  equity: number
  cash: number
  positionValue: number
  dailyReturn: NullableNumber
  benchmarkClose: NullableNumber
  benchmarkDailyReturn: NullableNumber
  excessReturn: NullableNumber
}

export interface PortfolioEvaluation {
  standard: string
  schemaVersion: string
  reportType: string
  status: string
  accountId: string
  asOfDate: string
  fromDate: string
  toDate: string
  openingDate: string
  sampleDays: number
  benchmark: { benchmarkCode: string; indexCode: string; benchmarkType: string; methodVersion: string }
  assumptions: {
    returnBasis: string
    annualizationDays: number
    riskFreeRateAnnual: number
    drawdownSign: string
    downsideThreshold: string
    maxDrawdownDurationUnit: string
    capitalInjectionTreatment: string
  }
  opening: { date: string; equity: number }
  closing: { equity: number; cash: number; positionValue: number }
  metrics: EvaluationMetrics
  dataQuality: {
    fillCount: number
    sampleDays: number
    priceMissingCount: number
    benchmarkMissingCount: number
    computedCash: number
    accountCash: number
    cashReconciles: boolean
    cashReconcileNote: string
  }
  capitalFlows: Array<{ entryDate: string; voucherNo: string; entryId: string; subjectCode: string; amount: number; description: string; treatment: string }>
  warnings: string[]
  daily: EvaluationDaily[]
}

export async function getPortfolioEvaluation(params: { accountId: string; fromDate: string; toDate: string; benchmarkCode: string; riskFreeRate: number }): Promise<PortfolioEvaluation> {
  return request<PortfolioEvaluation>({ url: '/quant/research/evaluations/v2/portfolio', method: 'GET', params })
}

export interface BrinsonSector {
  industryCode: string
  industryName: string
  allocationEffect: number
  selectionEffect: number
  interactionEffect: number
  totalEffect: number
  averagePortfolioWeight: number
  averageBenchmarkWeight: number
  days: number
}

export interface BrinsonDaily {
  tradeDate: string
  openingEquity: number
  cashWeight: number
  portfolioReturn: number
  benchmarkReturn: number
  excessReturn: number
  allocationEffect: number
  selectionEffect: number
  interactionEffect: number
  totalEffect: number
}

export interface BrinsonAttribution {
  standard: string
  schemaVersion: string
  status: string
  accountId: string
  requestedFromDate: string
  requestedToDate: string
  asOfDate: string
  usedFromDate: string
  usedToDate: string
  benchmark: {
    benchmarkCode: string
    benchmarkName: string
    benchmarkType: string
    official: boolean
    investable: boolean
    methodVersion: string
    benchmarkWeights: Record<string, number>
    benchmarkReturnMethod: string
    membershipSource: string
    membershipAsOf: string
    benchmarkMemberCount: number
    benchmarkMemberCounts: Record<string, number>
  }
  methodology: {
    model: string
    weightBasis: string
    allocation: string
    selection: string
    interaction: string
    cashSector: string
    linking: string
  }
  summary: {
    usedDays: number
    portfolioReturnCompounded: number
    benchmarkReturnCompounded: number
    excessReturnCompounded: number
    sumDailyPortfolioReturn: number
    sumDailyBenchmarkReturn: number
    sumDailyExcessReturn: number
    allocationEffect: number
    selectionEffect: number
    interactionEffect: number
    totalEffect: number
    linkingGap: number
  }
  sectors: BrinsonSector[]
  daily: BrinsonDaily[]
  warnings: string[]
  dataQuality: {
    requestedFromDate: string
    requestedToDate: string
    usedFromDate: string
    usedToDate: string
    daysRequested: number
    daysUsed: number
    skippedDates: Array<{ date: string; reason: string }>
    weightsMinSum: number
    weightsMaxSum: number
    benchmarkMemberCoverage: string
    computedCash: number
    cashReconciles: boolean
  }
}

export async function getBrinsonAttribution(params: { accountId: string; fromDate: string; toDate: string }): Promise<BrinsonAttribution> {
  return request<BrinsonAttribution>({ url: '/quant/research/attributions/brinson', method: 'GET', params })
}

export interface TcaAggregate {
  orderCount: number
  filledOrderCount: number
  cancelledOrderCount: number
  unfilledOrderCount: number
  orderFillRate: NullableNumber
  requestedQty: number
  filledQty: number
  quantityFillRate: NullableNumber
  plannedBuyQty: number
  filledBuyQtyVsPlan: number
  buyPlanFillRate: NullableNumber
  feeAmount: number
  filledAmount: number
  buyAmount: number
  sellAmount: number
  comparableOrderCount: number
  qtyWeightedAverageSlippageBps: NullableNumber
  simpleAverageSlippageBps: NullableNumber
  implementationShortfallAmount: NullableNumber
  averageEquity?: number
  averageEquitySampleDays?: number
  turnoverRate?: NullableNumber
  turnoverDefinition?: string
}

export interface TcaSummary {
  standard: string
  schemaVersion: string
  status: string
  accountId: string
  fromDate: string
  requestedToDate: string
  asOfDate: string
  effectiveToDate: string
  source: string
  excludedNonStrategyOrders: number
  overview: TcaAggregate
  byPolicy: Array<TcaAggregate & { policy: string; benchmarkStatus: string }>
  bySide: Array<TcaAggregate & { side: string }>
  slippage: {
    benchmark: string
    policy: string
    comparableOrderCount: number
    coverageOfFilledStrategyOrders: number
    qtyWeightedAverageSlippageBps: NullableNumber
    simpleAverageSlippageBps: NullableNumber
    implementationShortfallAmount: NullableNumber
    definition: string
    bySide: Array<{ side: string; comparableOrderCount: number; qtyWeightedAverageSlippageBps: NullableNumber; implementationShortfallAmount: NullableNumber }>
  }
  decisionReference: {
    basis: string
    note: string
    orderCount: number
    qty: number
    adverseMoveAmount: number
    qtyWeightedMoveBps: number
  }
  unfilledReasons: Array<{ status: string; reason: string; policy: string; opsDetail: string; orderCount: number; requestedQty: number; unfilledQty: number }>
  warnings: string[]
}

export async function getTcaSummary(params: { accountId: string; fromDate: string; toDate: string; asOf: string }): Promise<TcaSummary> {
  return request<TcaSummary>({ url: '/quant/research/tca/summary', method: 'GET', params })
}
