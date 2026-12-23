import { request } from '@/api/http'
import { expectRecord, expectRecordArray, readField, readString } from '@/api/runtime'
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

function toRule(value: unknown): QuantRule {
  const record = expectRecord(value, '量化规则')
  return {
    ruleId: readString(record, 'ruleId'), ruleName: readString(record, 'ruleName'),
    ruleType: readString(record, 'ruleType') === 'TRIGGER' ? 'TRIGGER' : 'SCORE',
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
          logic: readString(detail, 'logic') || undefined, passed: typeof detail.pass === 'boolean' ? detail.pass : undefined,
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
