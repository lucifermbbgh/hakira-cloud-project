import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
import type { UnknownRecord } from '@/api/runtime'

export interface HumanGlossaryTerm {
  code: string
  label: string
  description: string
  unit: string
}

export interface HumanGlossary {
  version: string
  [category: string]: string | HumanGlossaryTerm[]
}

export interface HumanEvidence {
  id: string
  label: string
  summary: string
}

export interface HumanWarning {
  source?: string
  level?: string
  text: string
  whatToDo?: string
}

export interface HumanFeedbackUse {
  state: string
  stateText: string
  reason: string
  evidenceRef?: string
}

export interface HumanDecisionBrief {
  asOfDate: string
  title: string
  focusStockName?: string
  statusText: string
  conclusionText: string
  reasons: {
    text: string
    evidenceRef?: string
    metricLabel?: string
    description?: string
    displayValue?: string
    unit?: string
    contributionText?: string
  }[]
  risks: { level?: string; levelText?: string; text: string }[]
  actionText: string
  confidence: {
    asOfDate?: string
    label: string
    sampleCount?: number
    sampleText?: string
    explanation?: string
  }
  feedbackUse: HumanFeedbackUse | null
  reviewSummary?: { label?: string; reviewDate?: string; text?: string; evidenceRef?: string }
  evidence: HumanEvidence[]
  technicalDetails: UnknownRecord
}

export interface HumanInFlightSummary {
  itemCount: number
  heldQty: number
  availableQty: number
  sellItemCount: number
  holdItemCount?: number
  needActionCount: number
  watchCount: number
  doneCount: number
}

export interface HumanInFlightGroup {
  title: string
  statusText: string
  conclusionText: string
  asOfDate: string
  detailRef: string
  summary: HumanInFlightSummary
  warnings: HumanWarning[]
  technicalDetails: UnknownRecord
}

export interface HumanInFlightPage {
  asOfDate: string
  requestedAsOfDate?: string
  title: string
  conclusionText: string
  summary: HumanInFlightSummary & { groupCount: number }
  page: number
  size: number
  total: number
  totalPages: number
  items: HumanInFlightGroup[]
  warnings: HumanWarning[]
}

export interface HumanInFlightItem {
  name: string
  stockCode: string
  holdingText: string
  actionText: string
  statusText: string
  reasonText: string
  resultText: string
  reviewText: string
  reviewed: boolean
  evidenceRef?: string
  evidence: HumanEvidence[]
  technicalDetails: UnknownRecord
}

export interface HumanInFlightDetail extends HumanInFlightGroup {
  exitDecisionDate?: string
  items: HumanInFlightItem[]
  review?: { reviewed: boolean; reviewDate?: string; text?: string }
  evidence: HumanEvidence[]
}

export interface HumanMetric {
  key: string
  label: string
  value: string
  description?: string
  primary?: boolean
  sampleText?: string
  evidenceRef?: string
}

export interface HumanPostSection {
  title: string
  headline: string
  primaryMetrics: HumanMetric[]
  metrics: HumanMetric[]
  warnings: HumanWarning[]
}

export interface HumanPostTrade {
  accountId: string
  fromDate: string
  toDate: string
  asOfDate: string
  title: string
  headline: string
  /** 后端基于全部评价指标生成的结构化完整总结；旧接口没有此字段。 */
  summaryNarrative?: HumanPostSummaryNarrative
  performance: HumanPostSection & { sampleText?: string; dataQualityText?: string }
  attribution: HumanPostSection & {
    sectors: {
      name: string
      weightContribution: string
      selectionContribution: string
      interactionContribution: string
      totalContribution: string
      averagePortfolioWeight: string
      averageBenchmarkWeight: string
    }[]
    coverageText?: string
    benchmarkText?: string
    methodText?: string
  }
  execution: HumanPostSection & {
    policySummaries: {
      label: string
      orderCount: number
      filledOrderCount: number
      cancelledOrderCount: number
      orderFillRate: string
      quantityFillRate: string
      feeAmount: string
      slippageText: string
    }[]
    note?: string
  }
  experience: {
    title: string
    headline: string
    statusText: string
    usableForDecision: boolean
    details: {
      label: string
      description?: string
      statusText: string
      summaryText?: string
      usableForDecision: boolean
      h5SignalText?: string
      h20Text?: string
      coverageText?: string
      evidenceRef?: string
    }[]
    warnings: HumanWarning[]
  }
  warnings: HumanWarning[]
  evidenceRefs: HumanEvidence[]
  technicalDetails: UnknownRecord
}

function optionalNumber(record: UnknownRecord, key: string): number | undefined {
  const value = readField(record, key)
  return value === undefined || value === null || value === '' ? undefined : Number(value)
}

function toEvidence(value: unknown): HumanEvidence[] {
  return expectRecordArray(value ?? [], '人类证据').map((item) => ({
    id: readString(item, 'id'), label: readString(item, 'label'), summary: readString(item, 'summary'),
  }))
}

function toWarnings(value: unknown): HumanWarning[] {
  return expectRecordArray(value ?? [], '人类提示').map((item) => ({
    source: readString(item, 'source') || undefined,
    level: readString(item, 'level') || undefined,
    text: readString(item, 'text'),
    whatToDo: readString(item, 'whatToDo') || undefined,
  }))
}

export interface HumanPostNarrativeSection {
  key?: string
  title: string
  text: string
  bullets?: string[]
}

export interface HumanPostSummaryNarrative {
  title?: string
  asOfDate?: string
  accountId?: string
  fromDate?: string
  toDate?: string
  coverage?: string
  sectionCount?: number
  sections: HumanPostNarrativeSection[]
}

function toSummaryNarrative(value: unknown): HumanPostSummaryNarrative | undefined {
  if (!value || typeof value !== 'object') return undefined
  const record = expectRecord(value, '阶段评价完整总结')
  const sections = expectRecordArray(readField(record, 'sections') ?? [], '阶段评价完整总结章节')
    .map((item) => {
      const bulletsValue = readField(item, 'bullets')
      return {
        key: readString(item, 'key') || undefined,
        title: readString(item, 'title'),
        text: readString(item, 'text'),
        bullets: Array.isArray(bulletsValue) ? bulletsValue.map((bullet) => String(bullet)).filter(Boolean) : [],
      }
    })
    .filter((section) => section.title || section.text || section.bullets.length > 0)
  return {
    title: readString(record, 'title') || undefined,
    asOfDate: readString(record, 'asOfDate') || undefined,
    accountId: readString(record, 'accountId') || undefined,
    fromDate: readString(record, 'fromDate') || undefined,
    toDate: readString(record, 'toDate') || undefined,
    coverage: readString(record, 'coverage') || undefined,
    sectionCount: optionalNumber(record, 'sectionCount'),
    sections,
  }
}

function toTechnical(value: unknown): UnknownRecord {
  return value ? expectRecord(value, '技术详情') : {}
}

function toFeedbackUse(value: unknown): HumanFeedbackUse | null {
  if (!value) return null
  const record = expectRecord(value, '反馈使用情况')
  return {
    state: readString(record, 'state'), stateText: readString(record, 'stateText'),
    reason: readString(record, 'reason'), evidenceRef: readString(record, 'evidenceRef') || undefined,
  }
}

function toInFlightSummary(value: unknown): HumanInFlightSummary {
  const record = expectRecord(value ?? {}, '持仓处置汇总')
  return {
    itemCount: optionalNumber(record, 'itemCount') ?? 0,
    heldQty: optionalNumber(record, 'heldQty') ?? 0,
    availableQty: optionalNumber(record, 'availableQty') ?? 0,
    sellItemCount: optionalNumber(record, 'sellItemCount') ?? 0,
    holdItemCount: optionalNumber(record, 'holdItemCount'),
    needActionCount: optionalNumber(record, 'needActionCount') ?? 0,
    watchCount: optionalNumber(record, 'watchCount') ?? 0,
    doneCount: optionalNumber(record, 'doneCount') ?? 0,
  }
}

function toInFlightGroup(value: unknown): HumanInFlightGroup {
  const record = expectRecord(value, '持仓处置组')
  return {
    title: readString(record, 'title'), statusText: readString(record, 'statusText'),
    conclusionText: readString(record, 'conclusionText'), asOfDate: readString(record, 'asOfDate'),
    detailRef: readString(record, 'detailRef'), summary: toInFlightSummary(readField(record, 'summary')),
    warnings: toWarnings(readField(record, 'warnings')), technicalDetails: toTechnical(readField(record, 'technicalDetails')),
  }
}

function toMetrics(value: unknown): HumanMetric[] {
  return expectRecordArray(value ?? [], '人类评价指标').map((item) => ({
    key: readString(item, 'key'), label: readString(item, 'label'), value: readString(item, 'value') || '未提供',
    description: readString(item, 'description') || undefined,
    primary: readField(item, 'primary') === true,
    sampleText: readString(item, 'sampleText') || undefined,
    evidenceRef: readString(item, 'evidenceRef') || undefined,
  }))
}

function toPostSection(value: unknown): HumanPostSection {
  const record = expectRecord(value ?? {}, '事后评价区块')
  return {
    title: readString(record, 'title'), headline: readString(record, 'headline'),
    primaryMetrics: toMetrics(readField(record, 'primaryMetrics')),
    metrics: toMetrics(readField(record, 'metrics')),
    warnings: toWarnings(readField(record, 'warnings')),
  }
}

export async function getHumanGlossary(): Promise<HumanGlossary> {
  const record = expectRecord(await request<unknown>({ url: '/quant/human/glossary', method: 'GET' }), '人类术语字典')
  const glossary: HumanGlossary = { version: readString(record, 'version') }
  for (const [category, value] of Object.entries(record)) {
    if (!Array.isArray(value)) continue
    glossary[category] = expectRecordArray(value, '术语项').map((item) => ({
      code: readString(item, 'code'), label: readString(item, 'label'),
      description: readString(item, 'description'), unit: readString(item, 'unit'),
    }))
  }
  return glossary
}

export async function getHumanDecisionBrief(decisionId: string, focusCode?: string): Promise<HumanDecisionBrief> {
  const record = expectRecord(await request<unknown>({
    url: `/quant/human/decisions/${encodeURIComponent(decisionId)}/brief`, method: 'GET', params: { focusCode: focusCode || undefined },
  }), '事前决策简报')
  const confidence = expectRecord(readField(record, 'confidence') ?? {}, '简报可信度')
  const reviewValue = readField(record, 'reviewSummary')
  const review = reviewValue ? expectRecord(reviewValue, '后续复盘摘要') : undefined
  return {
    asOfDate: readString(record, 'asOfDate'), title: readString(record, 'title'),
    focusStockName: readString(record, 'focusStockName') || undefined,
    statusText: readString(record, 'statusText'), conclusionText: readString(record, 'conclusionText'),
    reasons: expectRecordArray(readField(record, 'reasons') ?? [], '入选理由').map((item) => ({
      text: readString(item, 'text'), evidenceRef: readString(item, 'evidenceRef') || undefined,
      metricLabel: readString(item, 'metricLabel') || undefined, description: readString(item, 'description') || undefined,
      displayValue: readString(item, 'displayValue') || undefined, unit: readString(item, 'unit') || undefined,
      contributionText: readString(item, 'contributionText') || undefined,
    })),
    risks: expectRecordArray(readField(record, 'risks') ?? [], '决策风险').map((item) => ({
      level: readString(item, 'level') || undefined, levelText: readString(item, 'levelText') || undefined, text: readString(item, 'text'),
    })),
    actionText: readString(record, 'actionText'),
    confidence: {
      asOfDate: readString(confidence, 'asOfDate') || undefined, label: readString(confidence, 'label'),
      sampleCount: optionalNumber(confidence, 'sampleCount'), sampleText: readString(confidence, 'sampleText') || undefined,
      explanation: readString(confidence, 'explanation') || undefined,
    },
    feedbackUse: toFeedbackUse(readField(record, 'feedbackUse')),
    reviewSummary: review ? {
      label: readString(review, 'label') || undefined, reviewDate: readString(review, 'reviewDate') || undefined,
      text: readString(review, 'text') || undefined, evidenceRef: readString(review, 'evidenceRef') || undefined,
    } : undefined,
    evidence: toEvidence(readField(record, 'evidence')), technicalDetails: toTechnical(readField(record, 'technicalDetails')),
  }
}

export async function getHumanInFlightPage(params: { accountId: string; asOfDate?: string; page: number; size: number }): Promise<HumanInFlightPage> {
  const record = expectRecord(await request<unknown>({ url: '/quant/human/in-flight', method: 'GET', params }), '持仓处置分页')
  const page = optionalNumber(record, 'page') ?? params.page
  const size = optionalNumber(record, 'size') ?? params.size
  const total = optionalNumber(record, 'total') ?? 0
  return {
    asOfDate: readString(record, 'asOfDate'), requestedAsOfDate: readString(record, 'requestedAsOfDate') || undefined,
    title: readString(record, 'title'), conclusionText: readString(record, 'conclusionText'),
    summary: { ...toInFlightSummary(readField(record, 'summary')), groupCount: optionalNumber(expectRecord(readField(record, 'summary') ?? {}, '处置汇总'), 'groupCount') ?? 0 },
    page, size, total, totalPages: optionalNumber(record, 'totalPages') ?? Math.ceil(total / size),
    items: expectRecordArray(readField(record, 'items') ?? [], '持仓处置组').map(toInFlightGroup),
    warnings: toWarnings(readField(record, 'warnings')),
  }
}

export async function getHumanInFlightDetail(parentDecisionId: string, params: { accountId: string; asOfDate?: string }): Promise<HumanInFlightDetail> {
  const record = expectRecord(await request<unknown>({
    url: `/quant/human/in-flight/${encodeURIComponent(parentDecisionId)}`, method: 'GET', params,
  }), '持仓处置详情')
  const reviewValue = readField(record, 'review')
  const review = reviewValue ? expectRecord(reviewValue, '处置复盘') : undefined
  return {
    ...toInFlightGroup(record),
    exitDecisionDate: readString(record, 'exitDecisionDate') || undefined,
    items: expectRecordArray(readField(record, 'items') ?? [], '逐股处置').map((item) => ({
      name: readString(item, 'name'), stockCode: readString(item, 'stockCode'),
      holdingText: readString(item, 'holdingText'), actionText: readString(item, 'actionText'),
      statusText: readString(item, 'statusText'), reasonText: readString(item, 'reasonText'),
      resultText: readString(item, 'resultText'), reviewText: readString(item, 'reviewText'),
      reviewed: readField(item, 'reviewed') === true, evidenceRef: readString(item, 'evidenceRef') || undefined,
      evidence: toEvidence(readField(item, 'evidence')), technicalDetails: toTechnical(readField(item, 'technicalDetails')),
    })),
    review: review ? { reviewed: readField(review, 'reviewed') === true, reviewDate: readString(review, 'reviewDate') || undefined, text: readString(review, 'text') || undefined } : undefined,
    evidence: toEvidence(readField(record, 'evidence')),
  }
}

export async function getHumanPostTrade(params: { accountId: string; fromDate?: string; toDate?: string }): Promise<HumanPostTrade> {
  const record = expectRecord(await request<unknown>({ url: '/quant/human/post-trade', method: 'GET', params }), '阶段交易评价')
  const performanceValue = expectRecord(readField(record, 'performance') ?? {}, '组合表现')
  const attributionValue = expectRecord(readField(record, 'attribution') ?? {}, '行业归因')
  const executionValue = expectRecord(readField(record, 'execution') ?? {}, '执行质量')
  const experienceValue = expectRecord(readField(record, 'experience') ?? {}, '反馈经验')
  return {
    accountId: readString(record, 'accountId'),
    fromDate: readString(record, 'fromDate'), toDate: readString(record, 'toDate'), asOfDate: readString(record, 'asOfDate'),
    title: readString(record, 'title'), headline: readString(record, 'headline'),
    summaryNarrative: toSummaryNarrative(readField(record, 'summaryNarrative')),
    performance: {
      ...toPostSection(performanceValue), sampleText: readString(performanceValue, 'sampleText') || undefined,
      dataQualityText: readString(performanceValue, 'dataQualityText') || undefined,
    },
    attribution: {
      ...toPostSection(attributionValue),
      sectors: expectRecordArray(readField(attributionValue, 'sectors') ?? [], '行业归因明细').map((item) => ({
        name: readString(item, 'name'), weightContribution: readString(item, 'weightContribution'),
        selectionContribution: readString(item, 'selectionContribution'), interactionContribution: readString(item, 'interactionContribution'),
        totalContribution: readString(item, 'totalContribution'), averagePortfolioWeight: readString(item, 'averagePortfolioWeight'),
        averageBenchmarkWeight: readString(item, 'averageBenchmarkWeight'),
      })),
      coverageText: readString(attributionValue, 'coverageText') || undefined,
      benchmarkText: readString(attributionValue, 'benchmarkText') || undefined,
      methodText: readString(attributionValue, 'methodText') || undefined,
    },
    execution: {
      ...toPostSection(executionValue),
      policySummaries: expectRecordArray(readField(executionValue, 'policySummaries') ?? [], '执行方式明细').map((item) => ({
        label: readString(item, 'label'), orderCount: optionalNumber(item, 'orderCount') ?? 0,
        filledOrderCount: optionalNumber(item, 'filledOrderCount') ?? 0, cancelledOrderCount: optionalNumber(item, 'cancelledOrderCount') ?? 0,
        orderFillRate: readString(item, 'orderFillRate'), quantityFillRate: readString(item, 'quantityFillRate'),
        feeAmount: readString(item, 'feeAmount'), slippageText: readString(item, 'slippageText'),
      })),
      note: readString(executionValue, 'note') || undefined,
    },
    experience: {
      title: readString(experienceValue, 'title'), headline: readString(experienceValue, 'headline'),
      statusText: readString(experienceValue, 'statusText'), usableForDecision: readField(experienceValue, 'usableForDecision') === true,
      details: expectRecordArray(readField(experienceValue, 'details') ?? [], '反馈经验明细').map((item) => ({
        label: readString(item, 'label'), description: readString(item, 'description') || undefined,
        statusText: readString(item, 'statusText'), summaryText: readString(item, 'summaryText') || undefined,
        usableForDecision: readField(item, 'usableForDecision') === true,
        h5SignalText: readString(item, 'h5SignalText') || undefined, h20Text: readString(item, 'h20Text') || undefined,
        coverageText: readString(item, 'coverageText') || undefined, evidenceRef: readString(item, 'evidenceRef') || undefined,
      })),
      warnings: toWarnings(readField(experienceValue, 'warnings')),
    },
    warnings: toWarnings(readField(record, 'warnings')), evidenceRefs: toEvidence(readField(record, 'evidenceRefs')),
    technicalDetails: toTechnical(readField(record, 'technicalDetails')),
  }
}
