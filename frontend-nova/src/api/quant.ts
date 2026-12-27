import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readBoolean, readField, readNumber, readOptionalNumber, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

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
  ruleType: 'TRIGGER' | 'SCORE'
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

export interface QuantDecision {
  decisionId: string
  decisionDate: string
  source: 'RULE' | 'MANUAL'
  ruleId: string | null
  ruleVersion: number | null
  runId: string | null
  accountId: string
  totalBudget: number
  maxItems: number | null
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

export interface QuantDecisionDetail {
  decision: QuantDecision
  items: QuantDecisionItem[]
  review: QuantDecisionReview | null
  legacy: boolean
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
  winRate: number
  cumulativeNetPnl: number
  cumulativeFees: number
  avgNetReturn: number
  avgExcessReturn: number
  profitFactor?: number
  maxDrawdownPct: number
}

function toIndustry(record: UnknownRecord): QuantIndustry {
  return {
    industryCode: readString(record, 'industryCode'), industryName: readString(record, 'industryName'),
    standardCode: readString(record, 'standardCode'), parentCode: readString(record, 'parentCode'),
    level: readNumber(record, 'level'), memberCount: readNumber(record, 'memberCount'),
  }
}

export function toQuantRule(value: unknown): QuantRule {
  const record = expectRecord(value, '量化规则')
  return {
    ruleId: readString(record, 'ruleId'), ruleName: readString(record, 'ruleName'),
    ruleType: readString(record, 'ruleType') === 'TRIGGER' ? 'TRIGGER' : 'SCORE',
    logicOp: readString(record, 'logicOp') === 'OR' ? 'OR' : 'AND',
    industryCode: readString(record, 'industryCode'), description: readString(record, 'description'),
    topN: readOptionalNumber(record, 'topN'), status: readString(record, 'status'),
    version: readNumber(record, 'version'), createdBy: readString(record, 'createdBy'),
    createdAt: readString(record, 'createdAt'), updatedAt: readString(record, 'updatedAt'),
    items: expectRecordArray(readField(record, 'items') ?? [], '规则项').map((item) => ({
      seq: readOptionalNumber(item, 'seq'), metricCode: readString(item, 'metricCode'),
      operator: readString(item, 'operator') || undefined,
      threshold1: readOptionalNumber(item, 'threshold1'), threshold2: readOptionalNumber(item, 'threshold2'),
      weight: readOptionalNumber(item, 'weight'),
    })),
  }
}

function toRun(value: unknown): QuantRun {
  const record = expectRecord(value, '量化运行')
  return {
    runId: readString(record, 'runId'), ruleId: readString(record, 'ruleId'),
    ruleVersion: readNumber(record, 'ruleVersion'), tradeDate: readString(record, 'tradeDate'),
    industryCode: readString(record, 'industryCode'), status: readString(record, 'status'),
    universeSize: readNumber(record, 'universeSize'), hitCount: readNumber(record, 'hitCount'),
    avgScore: readOptionalNumber(record, 'avgScore'), topN: readOptionalNumber(record, 'topN'),
    createdAt: readString(record, 'createdAt'),
  }
}

export function toQuantRunDetail(value: unknown): QuantRunDetail {
  const record = expectRecord(value, '量化运行详情')
  return {
    run: toRun(readField(record, 'run')),
    results: expectRecordArray(readField(record, 'results') ?? [], '量化运行结果').map((result) => {
      const detail = expectRecord(readField(result, 'detail') ?? {}, '结果明细')
      return {
        rankNo: readNumber(result, 'rankNo'), code: readString(result, 'code'), name: readString(result, 'name'),
        score: readOptionalNumber(result, 'score'), triggered: readBoolean(result, 'triggered'),
        detail: {
          logic: readString(detail, 'logic') || undefined,
          passed: typeof detail.pass === 'boolean' ? detail.pass : undefined,
          items: expectRecordArray(readField(detail, 'items') ?? [], '结果指标项').map((item) => ({
            metricCode: readString(item, 'metricCode'), value: readOptionalNumber(item, 'value'),
            percentile: readOptionalNumber(item, 'percentile'), direction: readString(item, 'direction') || undefined,
            weight: readOptionalNumber(item, 'weight'), operator: readString(item, 'operator') || undefined,
            threshold1: readOptionalNumber(item, 'threshold1'), threshold2: readOptionalNumber(item, 'threshold2'),
            pass: typeof item.pass === 'boolean' ? item.pass : undefined,
          })),
        },
      }
    }),
  }
}

function readNullableString(record: UnknownRecord, ...keys: string[]): string | null {
  const value = readField(record, ...keys)
  return value === undefined || value === '' ? null : String(value)
}

export function toQuantDecision(value: unknown): QuantDecision {
  const record = expectRecord(value, '量化决策')
  return {
    decisionId: readString(record, 'decisionId'), decisionDate: readString(record, 'decisionDate'),
    source: readString(record, 'source') === 'MANUAL' ? 'MANUAL' : 'RULE',
    ruleId: readNullableString(record, 'ruleId'), ruleVersion: readOptionalNumber(record, 'ruleVersion') ?? null,
    runId: readNullableString(record, 'runId'), accountId: readString(record, 'accountId'),
    totalBudget: readNumber(record, 'totalBudget'), maxItems: readOptionalNumber(record, 'maxItems') ?? null,
    status: readString(record, 'status'), dataCutoff: readString(record, 'dataCutoff'),
    note: readString(record, 'note'), exitPolicy: expectRecord(readField(record, 'exitPolicy') ?? {}, '退出策略'),
    createdAt: readString(record, 'createdAt'), updatedAt: readString(record, 'updatedAt'),
  }
}

export function toQuantDecisionDetail(value: unknown): QuantDecisionDetail {
  const record = expectRecord(value, '决策详情')
  const reviewValue = readField(record, 'review')
  let review: QuantDecisionReview | null = null
  if (reviewValue) {
    const item = expectRecord(reviewValue, '复盘报告')
    const detail = expectRecord(readField(item, 'detail') ?? {}, '复盘明细')
    review = {
      reviewId: readString(item, 'reviewId'), reviewDate: readString(item, 'reviewDate'),
      buyAmount: readNumber(item, 'buyAmount'), sellAmount: readNumber(item, 'sellAmount'),
      fees: readNumber(item, 'fees'), grossPnl: readNumber(item, 'grossPnl'), netPnl: readNumber(item, 'netPnl'),
      netReturn: readNumber(item, 'netReturn'), benchmarkReturn: readNumber(item, 'benchmarkReturn'),
      excessReturn: readNumber(item, 'excessReturn'), mae: readNumber(item, 'mae'), mfe: readNumber(item, 'mfe'),
      openGapPct: readNumber(item, 'openGapPct'), win: readBoolean(item, 'win'),
      exitReason: readString(item, 'exitReason'), followUp: readString(item, 'followUp'),
      followUpNote: readString(item, 'followUpNote'), createdAt: readString(item, 'createdAt'),
      orderCount: readNumber(detail, 'orderCount'), fillCount: readNumber(detail, 'fillCount'),
      items: expectRecordArray(readField(detail, 'items') ?? [], '逐股复盘').map((row) => ({
        code: readString(row, 'code'), name: readString(row, 'name'), buyQty: readNumber(row, 'buyQty'),
        sellQty: readNumber(row, 'sellQty'), buyAvgPrice: readNumber(row, 'buyAvgPrice'),
        sellAvgPrice: readNumber(row, 'sellAvgPrice'), buyAmount: readNumber(row, 'buyAmount'),
        sellAmount: readNumber(row, 'sellAmount'), buyFees: readNumber(row, 'buyFees'), sellFees: readNumber(row, 'sellFees'),
        netPnl: readNumber(row, 'netPnl'), netReturn: readNumber(row, 'netReturn'), mae: readNumber(row, 'mae'),
        mfe: readNumber(row, 'mfe'), openGapPct: readNumber(row, 'openGapPct'),
      })),
    }
  }
  return {
    decision: toQuantDecision(readField(record, 'decision')), review,
    legacy: readBoolean(record, 'legacy'),
    items: expectRecordArray(readField(record, 'items') ?? [], '买前决策项').map((item) => ({
      rankNo: readNumber(item, 'rankNo'), code: readString(item, 'code'), name: readString(item, 'name'),
      score: readOptionalNumber(item, 'score'), triggered: readBoolean(item, 'triggered'),
      targetWeight: readNumber(item, 'targetWeight'), plannedQty: readNumber(item, 'plannedQty'),
      referencePrice: readNumber(item, 'referencePrice'), estimatedAmount: readNumber(item, 'estimatedAmount'),
    })),
  }
}

export async function getQuantIndustries(): Promise<QuantIndustry[]> {
  const data = await request<unknown>({ url: '/quant/industries', method: 'GET' })
  return expectRecordArray(data, '行业目录').map(toIndustry)
}

export async function getQuantMembers(industryCode?: string): Promise<QuantMember[]> {
  const data = await request<unknown>({ url: '/quant/industry/members', method: 'GET', params: { industryCode } })
  return expectRecordArray(data, '行业成员').map((record) => ({
    code: readString(record, 'code'), name: readString(record, 'name'), industryCode: readString(record, 'industryCode'),
  }))
}

export async function getQuantMetrics(): Promise<QuantMetric[]> {
  const data = await request<unknown>({ url: '/quant/metrics', method: 'GET' })
  return expectRecordArray(data, '指标目录').map((record) => ({
    metricCode: readString(record, 'metricCode'), metricName: readString(record, 'metricName'),
    category: readString(record, 'category'), direction: readString(record, 'direction'), unit: readString(record, 'unit'),
    windowDays: readNumber(record, 'windowDays'), formula: readString(record, 'formula'),
    description: readString(record, 'description'), version: readString(record, 'version'), status: readString(record, 'status'),
  }))
}

export async function getQuantMetricValues(tradeDate: string, code: string): Promise<QuantMetricValue[]> {
  const data = await request<unknown>({ url: '/quant/metrics/values', method: 'GET', params: { tradeDate, code } })
  return expectRecordArray(data, '指标值').map((record) => ({
    metricCode: readString(record, 'metricCode'), value: readOptionalNumber(record, 'value') ?? null,
  }))
}

export async function getQuantRules(): Promise<QuantRule[]> {
  const data = await request<unknown>({ url: '/quant/rules', method: 'GET' })
  return expectRecordArray(data, '量化规则').map(toQuantRule)
}

export async function getQuantRule(ruleId: string): Promise<QuantRule> {
  const data = await request<unknown>({ url: `/quant/rules/${encodeURIComponent(ruleId)}`, method: 'GET' })
  return toQuantRule(data)
}

export async function getQuantRuleRuns(ruleId: string, limit = 100): Promise<QuantRun[]> {
  const data = await request<unknown>({ url: `/quant/rules/${encodeURIComponent(ruleId)}/runs`, method: 'GET', params: { limit } })
  return expectRecordArray(data, '规则运行历史').map(toRun)
}

export async function getQuantRun(runId: string): Promise<QuantRunDetail> {
  const data = await request<unknown>({ url: `/quant/runs/${encodeURIComponent(runId)}`, method: 'GET' })
  return toQuantRunDetail(data)
}

export async function getQuantDecisions(params: { accountId?: string; date?: string; status?: string; source?: 'RULE' | 'MANUAL'; limit?: number } = {}): Promise<QuantDecision[]> {
  const data = await request<unknown>({ url: '/quant/decisions', method: 'GET', params: { ...params, limit: params.limit ?? 20 } })
  return expectRecordArray(data, '决策列表').map(toQuantDecision)
}

export async function getQuantDecision(decisionId: string): Promise<QuantDecisionDetail> {
  const data = await request<unknown>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}`, method: 'GET' })
  return toQuantDecisionDetail(data)
}

export async function previewQuantDecision(decisionId: string, tradeDate: string): Promise<QuantDecisionPreview> {
  const record = expectRecord(await request<unknown>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/preview`, method: 'GET', params: { tradeDate } }), 'T+1 预览')
  const summary = expectRecord(readField(record, 'summary') ?? {}, '预览汇总')
  return {
    decisionId: readString(record, 'decisionId'), tradeDate: readString(record, 'tradeDate'),
    exitPolicy: expectRecord(readField(record, 'exitPolicy') ?? {}, '退出策略'), feeModel: readString(record, 'feeModel'),
    summary: {
      openGapPct: readNumber(summary, 'openGapPct'), avgHypoNetReturnOpen: readNumber(summary, 'avgHypoNetReturnOpen'),
      avgHypoNetReturnClose: readNumber(summary, 'avgHypoNetReturnClose'), openStopCount: readNumber(summary, 'openStopCount'),
      intradayStopCount: readNumber(summary, 'intradayStopCount'), takeProfitCount: readNumber(summary, 'takeProfitCount'),
      allBarsAvailable: readBoolean(summary, 'allBarsAvailable'),
    },
    items: expectRecordArray(readField(record, 'items') ?? [], '预览明细').map((item) => ({
      code: readString(item, 'code'), name: readString(item, 'name'), plannedQty: readNumber(item, 'plannedQty'),
      referencePrice: readNumber(item, 'referencePrice'), available: readBoolean(item, 'available'),
      openGapPct: readOptionalNumber(item, 'openGapPct'), hypoNetReturnOpen: readOptionalNumber(item, 'hypoNetReturnOpen'),
      hypoNetReturnClose: readOptionalNumber(item, 'hypoNetReturnClose'), openStopTriggered: readBoolean(item, 'openStopTriggered'),
      intradayStopTouched: readBoolean(item, 'intradayStopTouched'), takeProfitTouched: readBoolean(item, 'takeProfitTouched'),
    })),
  }
}

export async function getQuantDecisionStats(params: { accountId?: string; from?: string; to?: string } = {}): Promise<QuantDecisionStats> {
  const record = expectRecord(await request<unknown>({ url: '/quant/decisions/stats', method: 'GET', params }), '决策统计')
  return {
    decisions: readNumber(record, 'decisions'), reviewed: readNumber(record, 'reviewed'), winRate: readNumber(record, 'winRate'),
    cumulativeNetPnl: readNumber(record, 'cumulativeNetPnl'), cumulativeFees: readNumber(record, 'cumulativeFees'),
    avgNetReturn: readNumber(record, 'avgNetReturn'), avgExcessReturn: readNumber(record, 'avgExcessReturn'),
    profitFactor: readOptionalNumber(record, 'profitFactor'), maxDrawdownPct: readNumber(record, 'maxDrawdownPct'),
  }
}

export async function getLatestResearchDate(): Promise<string> {
  const rules = await getQuantRules()
  const rule = rules.find((item) => item.ruleId === 'QR-MED-SCORE-V1') ?? rules[0]
  if (!rule) return ''
  const runs = await getQuantRuleRuns(rule.ruleId, 100)
  return runs.map((run) => run.tradeDate).filter(Boolean).sort().at(-1) ?? ''
}
