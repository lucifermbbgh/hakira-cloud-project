import { request } from '@/api/http'
import { getQuantDecision, getQuantRule, getQuantRun } from '@/api/quant'
import type { QuantDecision, QuantDecisionDetail, QuantRule, QuantRunDetail } from '@/api/quant'
import { expectRecord, readField, readString } from '@/api/runtime'
import { getTradeOrderDetail, getTradeOrders } from '@/api/trade'
import type { TradeOrder, TradeOrderDetail } from '@/api/trade'

export interface DecisionLegacyCompat {
  strategyMatchedOrderIds: string[]
  notice: string
}

export interface DecisionEvidence {
  detail: QuantDecisionDetail
  rule: QuantRule | null
  run: QuantRunDetail | null
  orders: TradeOrderDetail[]
  legacyCompat: DecisionLegacyCompat | null
}

export async function getDecisionOrders(decision: QuantDecision): Promise<TradeOrder[]> {
  const size = 100
  const matches: TradeOrder[] = []
  let page = 1
  let total = 0
  do {
    const result = await getTradeOrders({
      decisionId: decision.decisionId,
      accountId: decision.accountId,
      page,
      size,
    })
    total = result.total
    matches.push(...result.items)
    if (result.items.length === 0 && page * size < total) throw new Error('委托分页数据不完整，无法建立完整证据链')
    page += 1
  } while ((page - 1) * size < total)
  return matches
}

export async function getDecisionLegacyCompat(decisionId: string): Promise<DecisionLegacyCompat | null> {
  const data = await request<unknown>({ url: `/quant/decisions/${encodeURIComponent(decisionId)}/360`, method: 'GET' })
  const record = expectRecord(data, 'Decision 360')
  const value = readField(record, 'legacyCompat')
  if (!value) return null
  const compat = expectRecord(value, 'legacy 兼容信息')
  const rawIds = readField(compat, 'strategyMatchedOrderIds')
  return {
    strategyMatchedOrderIds: Array.isArray(rawIds)
      ? rawIds.filter((id): id is string => typeof id === 'string' && Boolean(id))
      : [],
    notice: readString(compat, 'notice') || '旧 strategy 文本命中仅供历史查阅，不是决策关联依据，也不计入执行证据或复盘。',
  }
}

export async function getDecisionEvidence(decisionId: string): Promise<DecisionEvidence> {
  const detail = await getQuantDecision(decisionId)
  const decision = detail.decision
  const ruleBased = decision.source === 'RULE'
  const [rule, run, orders, legacyCompat] = await Promise.all([
    ruleBased && decision.ruleId ? getQuantRule(decision.ruleId) : Promise.resolve(null),
    ruleBased && decision.runId ? getQuantRun(decision.runId) : Promise.resolve(null),
    getDecisionOrders(decision),
    detail.legacy ? getDecisionLegacyCompat(decisionId) : Promise.resolve(null),
  ])
  const orderDetails = await Promise.all(orders.map((order) => getTradeOrderDetail(order.orderId)))
  return { detail, rule, run, orders: orderDetails, legacyCompat }
}
