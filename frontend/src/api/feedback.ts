import { request } from '@/api/http'

export type NullableNumber = number | null

export interface FeedbackMetrics {
  reviewCount: NullableNumber
  winRate: NullableNumber
  netPnl: NullableNumber
  netReturn: NullableNumber
  profitFactor: NullableNumber
  avgWin: NullableNumber
  avgLoss: NullableNumber
  lossStreak: NullableNumber
  stopLossCount: NullableNumber
  pctStopped: NullableNumber
  daysSinceLastLoss: NullableNumber
}

export interface FeedbackSummary {
  accountId: string
  scopeType: 'STOCK' | 'INDUSTRY' | string
  scopeId: string
  windowDays: number
  requestedAsOf: string
  definitionVersion: string
  asOfDate: string | null
  status: 'OK' | 'NO_FEEDBACK_DATA' | string
  sampleCount: number
  fromDate: string | null
  toDate: string | null
  sourceDigest: string
  sourceReviewIds: string[]
  metrics: FeedbackMetrics
}

export interface FeedbackReview {
  reviewId: string
  decisionId: string
  reviewDate: string
  netPnl: number
  buyAmount: number
  buyFees: number
  exitReason: string
  win: boolean
  netReturn: number
  reviewNetPnl: number
  reviewWin: boolean
  source: string
}

export interface FeedbackReviews {
  accountId: string
  scopeType: string
  scopeId: string
  windowDays: number
  asOfDate: string
  sampleCount: number
  sourceDigest: string
  items: FeedbackReview[]
}

export interface FeedbackQuery {
  accountId: string
  scopeType: 'STOCK' | 'INDUSTRY'
  scopeId: string
  asOf: string
  window: 20
}

export async function getFeedbackSummary(params: FeedbackQuery): Promise<FeedbackSummary> {
  return request<FeedbackSummary>({ url: '/quant/feedback/summary', method: 'GET', params })
}

export async function getFeedbackReviews(params: FeedbackQuery): Promise<FeedbackReviews> {
  return request<FeedbackReviews>({ url: '/quant/feedback/reviews', method: 'GET', params })
}

export interface GateOutcome {
  status: string
  reviewCount: number
  winCount: number
  netPnl: number
  winRate: NullableNumber
  basis: string
  retrospectiveOnly: boolean
}

export interface GateBlockReason {
  message: string
  metric?: string
  threshold?: number
  type?: string
  value?: number
}

export interface GateCandidate {
  code: string
  name: string
  rankNo: number
  score: number
  wouldBlock: boolean
  gateDecision: 'WOULD_BLOCK' | 'WOULD_PASS' | 'NO_FEEDBACK_DATA' | string
  blockReasons: Array<string | GateBlockReason>
  feedback: {
    asOfDate: string | null
    requestedAsOf: string
    status: string
    sampleCount: number
    fromDate: string | null
    toDate: string | null
    sourceDigest: string
    metrics: FeedbackMetrics
  }
  subsequentOutcome: GateOutcome | null
}

export interface GateComparisonGroup {
  candidateCount: number
  candidatesWithOutcome: number
  reviewCount: number
  winCount: number
  netPnl: number
  winRate: NullableNumber
}

export interface FeedbackGatePreview {
  accountId: string
  ruleId: string
  date: string
  runId: string
  ruleVersion: number
  topN: number
  candidateCount: number
  windowDays: number
  definitionVersion: string
  outcomeAsOf: string
  shadowOnly: boolean
  productionPolicy: boolean
  thresholds: { lossStreakThreshold: number; source: string }
  candidates: GateCandidate[]
  comparison: { basis: string; blocked: GateComparisonGroup; unblocked: GateComparisonGroup }
  warnings: string[]
}

export async function getFeedbackGatePreview(params: { accountId: string; ruleId: string; date: string; window: 20; lossStreakThreshold: number; outcomeAsOf: string }): Promise<FeedbackGatePreview> {
  return request<FeedbackGatePreview>({ url: '/quant/feedback/gate-preview', method: 'GET', params })
}

export interface FactorHorizonSummary {
  horizonDays: number
  nDates: number
  nObs: number
  meanRankIc: NullableNumber
  sampleStatus: string
  reasons: Record<string, number>
}

export interface FactorValidation {
  validationId: string
  panelId: string
  metricCode: string
  dateFrom: string
  dateTo: string
  horizons: number[]
  sampleStatus: string
  warnings: Array<{ code: string; message: string; horizonDays?: number }>
  limitations: string[]
  status: string
  horizonSummaries: FactorHorizonSummary[]
}

export interface FactorPanel {
  panelId: string
  metricCode: string
  metricName: string
  tradeDayCount: number
  universeSize: number
  rowCount: number
  okCount: number
  missingCount: number
  coverageRatio: number
  warnings: string[]
  limitations: string[]
  status: string
}

export interface FactorValidationEvidence {
  validation: FactorValidation
  panel: FactorPanel
}

const feedbackMetricCodes = ['FB_WIN_RATE_20D', 'FB_NET_PNL_20D', 'FB_LOSS_STREAK']

export async function getFeedbackFactorEvidence(): Promise<FactorValidationEvidence[]> {
  const evidence = await Promise.all(feedbackMetricCodes.map(async (metricCode) => {
    const list = await request<{ items: Array<{ validationId: string; panelId: string }> }>({ url: '/quant/research/factor-validations', method: 'GET', params: { metricCode, limit: 1, offset: 0 } })
    const latest = list.items[0]
    if (!latest) return null
    const [validation, panel] = await Promise.all([
      request<FactorValidation>({ url: `/quant/research/factor-validations/${encodeURIComponent(latest.validationId)}`, method: 'GET' }),
      request<FactorPanel>({ url: `/quant/research/factor-panels/${encodeURIComponent(latest.panelId)}`, method: 'GET' }),
    ])
    return { validation, panel }
  }))
  return evidence.filter((item): item is FactorValidationEvidence => item !== null)
}
