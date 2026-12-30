import { request } from '@/api/http'
import type { PageResult } from '@/api/result'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface QuantPage<T> extends PageResult<T> {
  totalPages: number
}

export interface QuantIndustry {
  industryCode: string
  industryName: string
  standardCode: string
  parentCode: string
  level: number
  memberCount: number
}

export interface QuantMember {
  code: string
  name: string
  industryCode: string
}

export interface QuantMetric {
  metricCode: string
  metricName: string
  category: string
  direction: string
  unit: string
  windowDays: number
  formula: string
  description: string
  version: string
  status: string
}

export interface QuantMetricValue {
  metricCode: string
  value: number | null
}

export interface QuantRuleItem {
  seq?: number
  metricCode: string
  operator?: string
  threshold1?: number
  threshold2?: number
  weight?: number
}

export interface QuantRule {
  ruleId: string
  ruleName: string
  ruleType: 'TRIGGER' | 'SCORE' | 'EXIT' | string
  logicOp: 'AND' | 'OR'
  industryCode: string
  description: string
  topN?: number
  status: string
  version: number
  createdBy: string
  createdAt: string
  updatedAt: string
  items: QuantRuleItem[]
}

export interface QuantRulePayload {
  ruleId?: string
  ruleName: string
  ruleType: 'TRIGGER' | 'SCORE'
  logicOp: 'AND' | 'OR'
  industryCode: string
  description: string
  topN?: number
  status: string
  items: QuantRuleItem[]
}

export interface QuantRun {
  runId: string
  ruleId: string
  ruleVersion: number
  tradeDate: string
  industryCode: string
  status: string
  universeSize: number
  hitCount: number
  avgScore?: number
  topN?: number
  createdAt: string
}

export interface QuantResultItem {
  metricCode: string
  value?: number
  percentile?: number
  direction?: string
  weight?: number
  operator?: string
  threshold1?: number
  threshold2?: number
  pass?: boolean
}

export interface QuantResult {
  rankNo: number
  code: string
  name: string
  score?: number
  triggered: boolean
  detail: {
    logic?: string
    passed?: boolean
    items: QuantResultItem[]
  }
}

export interface QuantRunDetail {
  run: QuantRun
  results: QuantResult[]
}

function numberValue(record: UnknownRecord, key: string): number {
  return Number(readField(record, key) ?? 0)
}

function optionalNumber(record: UnknownRecord, key: string): number | undefined {
  const value = readField(record, key)
  return value === undefined || value === null ? undefined : Number(value)
}

function toQuantPage<T>(data: unknown, label: string, mapItem: (record: UnknownRecord) => T, page: number, size: number): QuantPage<T> {
  const record = expectRecord(data, label)
  const total = numberValue(record, 'total')
  const responseSize = numberValue(record, 'size') || size
  return {
    items: expectRecordArray(readField(record, 'items') ?? [], label).map(mapItem),
    total,
    page: numberValue(record, 'page') || page,
    size: responseSize,
    totalPages: numberValue(record, 'totalPages') || Math.ceil(total / responseSize),
  }
}

function toRule(value: unknown): QuantRule {
  const record = expectRecord(value, '量化规则')
  return {
    ruleId: readString(record, 'ruleId'), ruleName: readString(record, 'ruleName'),
    ruleType: readString(record, 'ruleType') || 'UNKNOWN',
    logicOp: readString(record, 'logicOp') === 'OR' ? 'OR' : 'AND', industryCode: readString(record, 'industryCode'),
    description: readString(record, 'description'), topN: optionalNumber(record, 'topN'), status: readString(record, 'status'),
    version: numberValue(record, 'version'), createdBy: readString(record, 'createdBy'), createdAt: readString(record, 'createdAt'), updatedAt: readString(record, 'updatedAt'),
    items: expectRecordArray(readField(record, 'items') ?? [], '规则项').map((item) => ({
      seq: optionalNumber(item, 'seq'), metricCode: readString(item, 'metricCode'), operator: readString(item, 'operator') || undefined,
      threshold1: optionalNumber(item, 'threshold1'), threshold2: optionalNumber(item, 'threshold2'), weight: optionalNumber(item, 'weight'),
    })),
  }
}

function toRun(value: unknown): QuantRun {
  const record = expectRecord(value, '量化运行')
  return {
    runId: readString(record, 'runId'), ruleId: readString(record, 'ruleId'), ruleVersion: numberValue(record, 'ruleVersion'),
    tradeDate: readString(record, 'tradeDate'), industryCode: readString(record, 'industryCode'), status: readString(record, 'status'),
    universeSize: numberValue(record, 'universeSize'), hitCount: numberValue(record, 'hitCount'), avgScore: optionalNumber(record, 'avgScore'),
    topN: optionalNumber(record, 'topN'), createdAt: readString(record, 'createdAt'),
  }
}

function toRunDetail(value: unknown): QuantRunDetail {
  const record = expectRecord(value, '量化运行详情')
  return {
    run: toRun(readField(record, 'run')),
    results: expectRecordArray(readField(record, 'results') ?? [], '量化运行结果').map((result) => {
      const detail = expectRecord(readField(result, 'detail') ?? {}, '结果明细')
      return {
        rankNo: numberValue(result, 'rankNo'), code: readString(result, 'code'), name: readString(result, 'name'), score: optionalNumber(result, 'score'),
        triggered: readField(result, 'triggered') === true,
        detail: {
          logic: readString(detail, 'logic') || undefined, passed: typeof readField(detail, 'passed', 'pass') === 'boolean' ? readField(detail, 'passed', 'pass') as boolean : undefined,
          items: expectRecordArray(readField(detail, 'items') ?? [], '结果指标项').map((item) => ({
            metricCode: readString(item, 'metricCode'), value: optionalNumber(item, 'value'), percentile: optionalNumber(item, 'percentile'),
            direction: readString(item, 'direction') || undefined, weight: optionalNumber(item, 'weight'), operator: readString(item, 'operator') || undefined,
            threshold1: optionalNumber(item, 'threshold1'), threshold2: optionalNumber(item, 'threshold2'), pass: typeof item.pass === 'boolean' ? item.pass : undefined,
          })),
        },
      }
    }),
  }
}

export async function getQuantIndustries(): Promise<QuantIndustry[]> {
  const data = await request<unknown>({ url: '/quant/industries', method: 'GET' })
  return expectRecordArray(data, '行业目录').map((record) => ({
    industryCode: readString(record, 'industryCode'), industryName: readString(record, 'industryName'), standardCode: readString(record, 'standardCode'),
    parentCode: readString(record, 'parentCode'), level: numberValue(record, 'level'), memberCount: numberValue(record, 'memberCount'),
  }))
}

export async function getQuantMembers(industryCode?: string): Promise<QuantMember[]> {
  const data = await request<unknown>({ url: '/quant/industry/members', method: 'GET', params: { industryCode } })
  return expectRecordArray(data, '行业成员').map((record) => ({ code: readString(record, 'code'), name: readString(record, 'name'), industryCode: readString(record, 'industryCode') }))
}

export async function getQuantMetrics(): Promise<QuantMetric[]> {
  const data = await request<unknown>({ url: '/quant/metrics', method: 'GET' })
  return expectRecordArray(data, '指标目录').map((record) => ({
    metricCode: readString(record, 'metricCode'), metricName: readString(record, 'metricName'), category: readString(record, 'category'), direction: readString(record, 'direction'),
    unit: readString(record, 'unit'), windowDays: numberValue(record, 'windowDays'), formula: readString(record, 'formula'), description: readString(record, 'description'),
    version: readString(record, 'version'), status: readString(record, 'status'),
  }))
}

export async function getQuantMetricValues(tradeDate: string, code: string): Promise<QuantMetricValue[]> {
  const data = await request<unknown>({ url: '/quant/metrics/values', method: 'GET', params: { tradeDate, code } })
  return expectRecordArray(data, '指标值').map((record) => ({ metricCode: readString(record, 'metricCode'), value: optionalNumber(record, 'value') ?? null }))
}

export interface QuantMetricObservation {
  code?: string
  name?: string
  tradeDate?: string
  value?: number | null
  percentile?: number | null
  direction?: string
  weight?: number | null
  operator?: string | null
  threshold1?: number | null
  threshold2?: number | null
  pass?: boolean | null
  contributionPoints?: number | null
  contributionShare?: number | null
  sourceLabel?: string
}

export interface DecisionRuleEvaluation {
  evaluationId?: string
  candidateCode: string
  evaluationType?: 'RULE' | 'CONSTRAINT' | 'DATA_QUALITY' | string
  ruleId?: string
  ruleName?: string
  ruleVersion?: number
  ruleType?: string
  outcome: 'PASS' | 'VETO' | 'INSUFFICIENT' | string
  reasonCode?: string
  reason?: string
  metrics?: {
    metricCode: string
    metricName?: string
    value?: number | null
    operator?: string | null
    threshold1?: number | null
    threshold2?: number | null
    pass?: boolean | null
    percentile?: number | null
    weight?: number | null
    contributionPoints?: number | null
    message?: string
  }[]
  evidenceRef?: string
  sourceRunId?: string
  evaluatedAt?: string
}

export interface QuantMetricSeriesItem {
  tradeDate: string
  metricCode: string
  code: string
  value: number | null
  computedAt: string
  cumulativeValue?: number | null
}

export async function getQuantMetricSeries(params: { metricCode: string; code: string; from?: string; to?: string; cumulative?: boolean }): Promise<QuantMetricSeriesItem[]> {
  const data = await request<unknown>({ url: '/quant/metrics/series', method: 'GET', params })
  return expectRecordArray(data, '指标时间序列').map((record) => ({
    tradeDate: readString(record, 'tradeDate'), metricCode: readString(record, 'metricCode'), code: readString(record, 'code'),
    value: optionalNumber(record, 'value') ?? null, computedAt: readString(record, 'computedAt'),
    cumulativeValue: optionalNumber(record, 'cumulativeValue') ?? null,
  }))
}

export async function getQuantRules(): Promise<QuantRule[]> {
  const data = await request<unknown>({ url: '/quant/rules', method: 'GET' })
  return expectRecordArray(data, '量化规则').map(toRule)
}

export function createQuantRule(payload: QuantRulePayload): Promise<unknown> {
  return request({ url: '/quant/rules', method: 'POST', data: payload })
}

export function updateQuantRule(ruleId: string, payload: QuantRulePayload): Promise<unknown> {
  return request({ url: `/quant/rules/${encodeURIComponent(ruleId)}`, method: 'PUT', data: payload })
}

export async function runQuantRule(ruleId: string, tradeDate: string): Promise<QuantRunDetail> {
  const data = await request<unknown>({ url: `/quant/rules/${encodeURIComponent(ruleId)}/run`, method: 'POST', params: { tradeDate } })
  return toRunDetail(data)
}

export async function getQuantRuleRuns(ruleId: string, limit = 20): Promise<QuantRun[]> {
  const data = await request<unknown>({ url: `/quant/rules/${encodeURIComponent(ruleId)}/runs`, method: 'GET', params: { limit } })
  return expectRecordArray(data, '规则运行历史').map(toRun)
}

export async function getQuantRun(runId: string): Promise<QuantRunDetail> {
  const data = await request<unknown>({ url: `/quant/runs/${encodeURIComponent(runId)}`, method: 'GET' })
  return toRunDetail(data)
}

export interface QuantDecision {
  decisionId: string
  decisionDate: string
  ruleId: string
  ruleVersion: number
  runId: string
  accountId: string
  totalBudget: number
  maxItems: number
  status: string
  dataCutoff: string
  note: string
  exitPolicy: Record<string, unknown>
  createdAt: string
  updatedAt: string
}

export interface QuantDecisionItem {
  rankNo: number
  code: string
  name: string
  score?: number
  triggered: boolean
  targetWeight: number
  plannedQty: number
  referencePrice: number
  estimatedAmount: number
}

export interface QuantReviewItem {
  code: string
  name: string
  buyQty: number
  sellQty: number
  buyAvgPrice: number
  sellAvgPrice: number
  buyAmount: number
  sellAmount: number
  buyFees: number
  sellFees: number
  netPnl: number
  netReturn: number
  mae: number
  mfe: number
  openGapPct: number
}

export interface QuantDecisionReview {
  reviewId: string
  reviewDate: string
  buyAmount: number
  sellAmount: number
  fees: number
  grossPnl: number
  netPnl: number
  netReturn: number
  benchmarkReturn: number
  excessReturn: number
  mae: number
  mfe: number
  openGapPct: number
  win: boolean
  exitReason: string
  followUp: string
  followUpNote: string
  createdAt: string
  items: QuantReviewItem[]
  orderCount: number
  fillCount: number
}

export interface DecisionFeedbackUse {
  state: string
  stateText: string
  reason: string
  evidenceRef?: string
}

export interface QuantDecisionDetail {
  decision: QuantDecision
  items: QuantDecisionItem[]
  review: QuantDecisionReview | null
  reviewPrecheck?: Decision360Precheck
  feedbackUse?: DecisionFeedbackUse | null
}

export interface QuantPreviewItem {
  code: string
  name: string
  plannedQty: number
  referencePrice: number
  available: boolean
  openGapPct?: number
  hypoNetReturnOpen?: number
  hypoNetReturnClose?: number
  openStopTriggered: boolean
  intradayStopTouched: boolean
  takeProfitTouched: boolean
}

export interface QuantDecisionPreview {
  decisionId: string
  tradeDate: string
  exitPolicy: Record<string, unknown>
  items: QuantPreviewItem[]
  summary: {
    openGapPct: number
    avgHypoNetReturnOpen: number
    avgHypoNetReturnClose: number
    openStopCount: number
    intradayStopCount: number
    takeProfitCount: number
    allBarsAvailable: boolean
  }
  feeModel: string
}

export interface QuantDecisionStats {
  decisions: number
  reviewed: number
  winRate: number | null
  cumulativeNetPnl: number
  cumulativeFees: number
  avgNetReturn: number | null
  avgExcessReturn: number | null
  profitFactor?: number
  maxDrawdownPct: number | null
}

function toDecision(value: unknown): QuantDecision {
  const record = expectRecord(value, '量化决策')
  return {
    decisionId: readString(record, 'decisionId'), decisionDate: readString(record, 'decisionDate'), ruleId: readString(record, 'ruleId'),
    ruleVersion: numberValue(record, 'ruleVersion'), runId: readString(record, 'runId'), accountId: readString(record, 'accountId'),
    totalBudget: numberValue(record, 'totalBudget'), maxItems: numberValue(record, 'maxItems'), status: readString(record, 'status'),
    dataCutoff: readString(record, 'dataCutoff'), note: readString(record, 'note'), exitPolicy: expectRecord(readField(record, 'exitPolicy') ?? {}, '退出策略'),
    createdAt: readString(record, 'createdAt'), updatedAt: readString(record, 'updatedAt'),
  }
}

function toDecisionReviewPrecheck(value: unknown): Decision360Precheck | undefined {
  if (!value) return undefined
  const record = expectRecord(value, '复盘前置检查')
  return {
    state: readString(record, 'state'),
    canReview: readField(record, 'canReview') === true,
    canCancel: readField(record, 'canCancel') === true,
    primaryBlocker: readString(record, 'primaryBlocker') || null,
    blockers: expectRecordArray(readField(record, 'blockers') ?? [], '复盘阻塞').map((item) => ({
      code: readString(item, 'code'), message: readString(item, 'message'), nextStep: readString(item, 'nextStep') || undefined, action: readString(item, 'action') || undefined,
    })),
    warnings: expectRecordArray(readField(record, 'warnings') ?? [], '复盘提示').map((item) => ({
      code: readString(item, 'code'), message: readString(item, 'message'), nextStep: readString(item, 'nextStep') || undefined, action: readString(item, 'action') || undefined,
    })),
    counts: expectRecord(readField(record, 'counts') ?? {}, '复盘计数') as Decision360Precheck['counts'],
    executionWindow: expectRecord(readField(record, 'executionWindow') ?? {}, '执行窗口'),
    reviewCount: numberValue(record, 'reviewCount'), reviewAuditCount: numberValue(record, 'reviewAuditCount'),
    formalEligible: readField(record, 'formalEligible') === true, legacy: readField(record, 'legacy') === true,
  }
}

function toDecisionFeedbackUse(value: unknown): DecisionFeedbackUse | null {
  if (!value) return null
  const record = expectRecord(value, '反馈使用情况')
  return {
    state: readString(record, 'state'), stateText: readString(record, 'stateText'),
    reason: readString(record, 'reason'), evidenceRef: readString(record, 'evidenceRef') || undefined,
  }
}

function toDecisionDetail(value: unknown): QuantDecisionDetail {
  const record = expectRecord(value, '决策详情')
  const reviewValue = readField(record, 'review')
  let review: QuantDecisionReview | null = null
  if (reviewValue) {
    const item = expectRecord(reviewValue, '复盘报告')
    const detail = expectRecord(readField(item, 'detail') ?? {}, '复盘明细')
    review = {
      reviewId: readString(item, 'reviewId'), reviewDate: readString(item, 'reviewDate'), buyAmount: numberValue(item, 'buyAmount'), sellAmount: numberValue(item, 'sellAmount'),
      fees: numberValue(item, 'fees'), grossPnl: numberValue(item, 'grossPnl'), netPnl: numberValue(item, 'netPnl'), netReturn: numberValue(item, 'netReturn'),
      benchmarkReturn: numberValue(item, 'benchmarkReturn'), excessReturn: numberValue(item, 'excessReturn'), mae: numberValue(item, 'mae'), mfe: numberValue(item, 'mfe'),
      openGapPct: numberValue(item, 'openGapPct'), win: readField(item, 'win') === true, exitReason: readString(item, 'exitReason'), followUp: readString(item, 'followUp'),
      followUpNote: readString(item, 'followUpNote'), createdAt: readString(item, 'createdAt'), orderCount: numberValue(detail, 'orderCount'), fillCount: numberValue(detail, 'fillCount'),
      items: expectRecordArray(readField(detail, 'items') ?? [], '逐股复盘').map((row) => ({
        code: readString(row, 'code'), name: readString(row, 'name'), buyQty: numberValue(row, 'buyQty'), sellQty: numberValue(row, 'sellQty'),
        buyAvgPrice: numberValue(row, 'buyAvgPrice'), sellAvgPrice: numberValue(row, 'sellAvgPrice'), buyAmount: numberValue(row, 'buyAmount'), sellAmount: numberValue(row, 'sellAmount'),
        buyFees: numberValue(row, 'buyFees'), sellFees: numberValue(row, 'sellFees'), netPnl: numberValue(row, 'netPnl'), netReturn: numberValue(row, 'netReturn'),
        mae: numberValue(row, 'mae'), mfe: numberValue(row, 'mfe'), openGapPct: numberValue(row, 'openGapPct'),
      })),
    }
  }
  return {
    decision: toDecision(readField(record, 'decision')), review,
    reviewPrecheck: toDecisionReviewPrecheck(readField(record, 'reviewPrecheck')),
    feedbackUse: toDecisionFeedbackUse(readField(record, 'feedbackUse')),
    items: expectRecordArray(readField(record, 'items') ?? [], '买前决策项').map((item) => ({
      rankNo: numberValue(item, 'rankNo'), code: readString(item, 'code'), name: readString(item, 'name'), score: optionalNumber(item, 'score'),
      triggered: readField(item, 'triggered') === true, targetWeight: numberValue(item, 'targetWeight'), plannedQty: numberValue(item, 'plannedQty'),
      referencePrice: numberValue(item, 'referencePrice'), estimatedAmount: numberValue(item, 'estimatedAmount'),
    })),
  }
}

export async function getQuantDecisions(params: { accountId?: string; date?: string; status?: string; limit?: number } = {}): Promise<QuantDecision[]> {
  const data = await request<unknown>({ url: '/quant/decisions', method: 'GET', params: { ...params, limit: params.limit ?? 20 } })
  return expectRecordArray(data, '决策列表').map(toDecision)
}

export async function getQuantDecisionPage(params: { accountId?: string; date?: string; status?: string; source?: string; page: number; size: number }): Promise<QuantPage<QuantDecision>> {
  const data = await request<unknown>({ url: '/quant/decisions/page', method: 'GET', params })
  return toQuantPage(data, '买入决策分页', toDecision, params.page, params.size)
}

export async function getQuantDecision(decisionId: string): Promise<QuantDecisionDetail> {
  const data = await request<unknown>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}`, method: 'GET' })
  return toDecisionDetail(data)
}

export interface CreateQuantDecisionPayload {
  runId: string
  accountId: string
  totalBudget: number
  maxItems?: number
  exitPolicy?: Record<string, unknown>
  note?: string
  backfill?: boolean
  backfillReason?: string
}

export async function createQuantDecision(payload: CreateQuantDecisionPayload): Promise<QuantDecisionDetail> {
  const data = await request<unknown>({ url: '/quant/decisions', method: 'POST', data: payload })
  return toDecisionDetail(data)
}

export function confirmQuantDecision(decisionId: string): Promise<unknown> {
  return request({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/confirm`, method: 'POST' })
}

export function cancelQuantDecision(decisionId: string): Promise<unknown> {
  return request({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/cancel`, method: 'POST' })
}

export async function previewQuantDecision(decisionId: string, tradeDate: string): Promise<QuantDecisionPreview> {
  const record = expectRecord(await request<unknown>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/preview`, method: 'GET', params: { tradeDate } }), 'T+1 预览')
  const summary = expectRecord(readField(record, 'summary') ?? {}, '预览汇总')
  return {
    decisionId: readString(record, 'decisionId'), tradeDate: readString(record, 'tradeDate'), exitPolicy: expectRecord(readField(record, 'exitPolicy') ?? {}, '退出策略'),
    summary: { openGapPct: numberValue(summary, 'openGapPct'), avgHypoNetReturnOpen: numberValue(summary, 'avgHypoNetReturnOpen'), avgHypoNetReturnClose: numberValue(summary, 'avgHypoNetReturnClose'), openStopCount: numberValue(summary, 'openStopCount'), intradayStopCount: numberValue(summary, 'intradayStopCount'), takeProfitCount: numberValue(summary, 'takeProfitCount'), allBarsAvailable: readField(summary, 'allBarsAvailable') === true },
    feeModel: readString(record, 'feeModel'),
    items: expectRecordArray(readField(record, 'items') ?? [], '预览明细').map((item) => ({
      code: readString(item, 'code'), name: readString(item, 'name'), plannedQty: numberValue(item, 'plannedQty'), referencePrice: numberValue(item, 'referencePrice'), available: readField(item, 'available') === true,
      openGapPct: optionalNumber(item, 'openGapPct'), hypoNetReturnOpen: optionalNumber(item, 'hypoNetReturnOpen'), hypoNetReturnClose: optionalNumber(item, 'hypoNetReturnClose'),
      openStopTriggered: readField(item, 'openStopTriggered') === true, intradayStopTouched: readField(item, 'intradayStopTouched') === true, takeProfitTouched: readField(item, 'takeProfitTouched') === true,
    })),
  }
}

export function reviewQuantDecision(decisionId: string, payload: { reviewDate?: string; exitReason?: string; followUp?: string; followUpNote?: string }): Promise<unknown> {
  return request({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/review`, method: 'POST', data: payload })
}

export async function getQuantDecisionStats(params: { accountId?: string; from?: string; to?: string } = {}): Promise<QuantDecisionStats> {
  const record = expectRecord(await request<unknown>({ url: '/quant/decisions/stats', method: 'GET', params }), '决策统计')
  return {
    decisions: numberValue(record, 'decisions'), reviewed: numberValue(record, 'reviewed'), winRate: optionalNumber(record, 'winRate') ?? null, cumulativeNetPnl: numberValue(record, 'cumulativeNetPnl'),
    cumulativeFees: numberValue(record, 'cumulativeFees'), avgNetReturn: optionalNumber(record, 'avgNetReturn') ?? null, avgExcessReturn: optionalNumber(record, 'avgExcessReturn') ?? null,
    profitFactor: optionalNumber(record, 'profitFactor'), maxDrawdownPct: optionalNumber(record, 'maxDrawdownPct') ?? null,
  }
}

export interface Decision360Blocker {
  code: string
  message: string
  nextStep?: string
  action?: string
}

export interface Decision360Precheck {
  state: string
  canReview: boolean
  canCancel: boolean
  primaryBlocker: string | null
  blockers: Decision360Blocker[]
  warnings: Decision360Blocker[]
  counts: {
    plannedQty?: number
    linkedOrderCount?: number
    linkedFillCount?: number
    buyQty?: number
    sellQty?: number
    openQty?: number
    reviewCount?: number
    reviewAuditCount?: number
  }
  executionWindow?: { decisionDate?: string; nextTradingDate?: string | null; today?: string; passed?: boolean }
  reviewCount?: number
  reviewAuditCount?: number
  formalEligible?: boolean
  legacy?: boolean
}

export interface Decision360TimelineItem {
  at: string
  type?: string
  title?: string
  actor?: string
  refId?: string
}

export interface Decision360Missing {
  field: string
  reason?: string
}

export interface Decision360SnapshotRule {
  ruleId: string
  ruleVersion?: number
  currentVersion?: number
  definitionComplete?: boolean
  ruleName?: string
  ruleType?: string
  logicOp?: string
  industryCode?: string
  topN?: number
  description?: string
  status?: string
  items?: QuantRuleItem[]
  warnings?: unknown[]
}

export interface Decision360FactorItem {
  metricCode: string
  rawValue?: number | null
  percentile?: number | null
  direction?: string
  weight?: number | null
  contributionPoints?: number | null
  contributionShare?: number | null
  pass?: boolean | null
  operator?: string | null
  threshold1?: number | null
  threshold2?: number | null
}

export interface Decision360FactorTrace {
  code: string
  name?: string
  selected?: boolean
  rankNo?: number
  score?: number | null
  triggered?: boolean
  traceStatus?: string
  items?: Decision360FactorItem[]
}

export interface Decision360Candidate {
  code: string
  name?: string
  rankNo?: number
  score?: number | null
  triggered?: boolean
  selected?: boolean
  orderable?: boolean
  reasonCode?: string
  reason?: string | null
}

export interface Decision360Calculation {
  code: string
  targetWeight?: number
  targetAmount?: number
  referencePrice?: number
  plannedQty?: number
  estimatedAmount?: number
  formula?: string
  inputs?: { totalBudget?: number; targetWeight?: number; referencePrice?: number; lotSize?: number }
  rounding?: string
}

export interface Decision360Snapshot {
  schemaVersion?: string
  contentHash?: string
  captureStage?: string
  dataCutoff?: string
  createdAt?: string
  frozenAt?: string | null
  universe?: { type?: string; industryCode?: string; size?: number; runId?: string; codes?: string[]; note?: string | null }
  rule?: Decision360SnapshotRule | null
  metrics?: QuantMetric[]
  metricsDefinitionComplete?: boolean
  factorTrace?: Decision360FactorTrace[]
  candidates?: Decision360Candidate[]
  constraints?: Record<string, unknown>
  calculation?: Decision360Calculation[]
  sourceRefs?: unknown[]
  unknowns?: { field?: string; reason?: string; detail?: string }[]
  roundingNote?: string | null
  factorTraceNotApplicable?: boolean | string
}

export interface Decision360 {
  generatedAt: string
  decisionId: string
  legacy: boolean
  formalEligible: boolean
  decision?: {
    decisionId?: string
    source?: string
    decisionDate?: string
    accountId?: string
    ruleId?: string
    ruleVersion?: number
    runId?: string
    totalBudget?: number
    maxItems?: number
    status?: string
    dataCutoff?: string
    note?: string
    backfill?: boolean
    backfillReason?: string
    createdAt?: string
    createdBy?: string
    exitPolicy?: Record<string, unknown>
  }
  items?: QuantDecisionItem[]
  feedbackUse?: DecisionFeedbackUse | null
  precheck: Decision360Precheck
  decisionDoc: {
    completeness?: { frozen?: boolean; memoFrozen?: boolean }
    provenance?: Record<string, string>
    memo?: unknown
    snapshot?: Decision360Snapshot | null
  }
  execution: {
    linked: boolean
    orders: Record<string, unknown>[]
    fills: Record<string, unknown>[]
    vouchers: Record<string, unknown>[]
    voucherGaps: Record<string, unknown>[]
    auditLog: Record<string, unknown>[]
    reconciliation?: Record<string, unknown>[]
    ops?: Record<string, unknown>[]
    summary?: { orderCount?: number; fillCount?: number; buyAmount?: number | null; sellAmount?: number | null; fees?: number | null }
  }
  review?: QuantDecisionReview | null
  reviewAudits?: Record<string, unknown>[]
  ruleEvaluations?: DecisionRuleEvaluation[]
  timeline: Decision360TimelineItem[]
  missing: Decision360Missing[]
  legacyCompat?: {
    isLegacy?: boolean
    snapshotMissing?: boolean
    strategyMatchedOrderCount?: number
    strategyMatchedOrderIds?: string[]
    notice?: string
  } | null
}

export async function getQuantDecision360(decisionId: string): Promise<Decision360> {
  return request<Decision360>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/360`, method: 'GET' })
}

export interface ExitDecision {
  exitDecisionId: string
  parentDecisionId: string
  decisionType: 'SELL' | string
  source: string
  decisionDate: string
  dataCutoff: string
  accountId: string
  status: string
  policyJson: string
  parentRuleId: string
  parentRuleVersion: number
  note: string
  createdAt: string
  createdBy: string
  updatedAt: string
  confirmedAt?: string
  confirmedBy?: string
}

export interface ExitDecisionItem {
  code: string
  name: string
  heldQty: number | null
  availableQty: number | null
  buyAmount: number | null
  buyFees: number | null
  avgCost: number | null
  observedPrice: number | null
  sellAmount: number | null
  sellFees: number | null
  netReturn: number | null
  action: 'SELL' | 'HOLD' | string
  exitReason: string
  detail: Record<string, unknown>
}

export interface ExitDecisionDetail {
  decision: ExitDecision
  items: ExitDecisionItem[]
  parentDecision: QuantDecision | null
  execution: {
    linked: boolean
    orders: Record<string, unknown>[]
    fills: Record<string, unknown>[]
  }
}

function toExitDecision(value: unknown): ExitDecision {
  const record = expectRecord(value, '卖出决策')
  return {
    exitDecisionId: readString(record, 'exitDecisionId'), parentDecisionId: readString(record, 'parentDecisionId'),
    decisionType: readString(record, 'decisionType') || 'SELL', source: readString(record, 'source'), decisionDate: readString(record, 'decisionDate'),
    dataCutoff: readString(record, 'dataCutoff'), accountId: readString(record, 'accountId'), status: readString(record, 'status'),
    policyJson: readString(record, 'policyJson'), parentRuleId: readString(record, 'parentRuleId'), parentRuleVersion: numberValue(record, 'parentRuleVersion'),
    note: readString(record, 'note'), createdAt: readString(record, 'createdAt'), createdBy: readString(record, 'createdBy'), updatedAt: readString(record, 'updatedAt'),
    confirmedAt: readString(record, 'confirmedAt') || undefined, confirmedBy: readString(record, 'confirmedBy') || undefined,
  }
}

export type ExitDecisionPage = QuantPage<ExitDecision>

export async function getExitDecisionPage(params: { accountId?: string; date?: string; status?: string; page: number; size: number }): Promise<ExitDecisionPage> {
  const data = await request<unknown>({ url: '/quant/exit-decisions/page', method: 'GET', params })
  return toQuantPage(data, '卖出决策分页', toExitDecision, params.page, params.size)
}

export async function getExitDecisions(params: { accountId?: string; date?: string; status?: string; limit?: number } = {}): Promise<ExitDecision[]> {
  const data = await request<unknown>({ url: '/quant/exit-decisions', method: 'GET', params: { ...params, limit: params.limit ?? 20 } })
  return expectRecordArray(data, '卖出决策列表').map(toExitDecision)
}

export async function getExitDecision(exitDecisionId: string): Promise<ExitDecisionDetail> {
  const record = expectRecord(await request<unknown>({ url: `/quant/exit-decisions/${encodeURIComponent(exitDecisionId)}`, method: 'GET' }), '卖出决策详情')
  const execution = expectRecord(readField(record, 'execution') ?? {}, '卖出执行证据')
  return {
    decision: toExitDecision(readField(record, 'decision')),
    items: expectRecordArray(readField(record, 'items') ?? [], '卖出决策明细').map((item) => ({
      code: readString(item, 'code'), name: readString(item, 'name'), heldQty: optionalNumber(item, 'heldQty') ?? null,
      availableQty: optionalNumber(item, 'availableQty') ?? null, buyAmount: optionalNumber(item, 'buyAmount') ?? null,
      buyFees: optionalNumber(item, 'buyFees') ?? null, avgCost: optionalNumber(item, 'avgCost') ?? null,
      observedPrice: optionalNumber(item, 'observedPrice') ?? null, sellAmount: optionalNumber(item, 'sellAmount') ?? null,
      sellFees: optionalNumber(item, 'sellFees') ?? null, netReturn: optionalNumber(item, 'netReturn') ?? null,
      action: readString(item, 'action') || 'UNKNOWN', exitReason: readString(item, 'exitReason'),
      detail: expectRecord(readField(item, 'detail') ?? {}, '卖出判断明细'),
    })),
    parentDecision: readField(record, 'parentDecision') ? toDecision(readField(record, 'parentDecision')) : null,
    execution: {
      linked: readField(execution, 'linked') === true,
      orders: expectRecordArray(readField(execution, 'orders') ?? [], '卖出关联委托'),
      fills: expectRecordArray(readField(execution, 'fills') ?? [], '卖出关联成交'),
    },
  }
}

export function createExitDecision(payload: { parentDecisionId: string; tradeDate: string; note?: string }): Promise<unknown> {
  return request({ url: '/quant/exit-decisions', method: 'POST', data: payload })
}

export function confirmExitDecision(exitDecisionId: string): Promise<unknown> {
  return request({ url: `/quant/exit-decisions/${encodeURIComponent(exitDecisionId)}/confirm`, method: 'POST' })
}
