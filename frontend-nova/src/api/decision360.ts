import { getQuantDecision, getQuantRule, getQuantRun } from '@/api/quant'
import type { QuantDecision, QuantDecisionDetail, QuantRule, QuantRunDetail } from '@/api/quant'
import { getTradeOrderDetail, getTradeOrders } from '@/api/trade'
import type { TradeOrder, TradeOrderDetail } from '@/api/trade'

export interface DecisionEvidence {
  detail: QuantDecisionDetail
  rule: QuantRule
  run: QuantRunDetail
  orders: TradeOrderDetail[]
}

export async function getDecisionOrders(decision: QuantDecision): Promise<TradeOrder[]> {
  const size = 100
  const matches: TradeOrder[] = []
  let page = 1
  let total = 0
  do {
    const result = await getTradeOrders({
      accountId: decision.accountId,
      fromDate: decision.decisionDate,
      page,
      size,
    })
    total = result.total
    matches.push(...result.items.filter((order) => order.strategy === decision.decisionId))
    if (result.items.length === 0 && page * size < total) throw new Error('委托分页数据不完整，无法建立完整证据链')
    page += 1
  } while ((page - 1) * size < total)
  return matches
}

export async function getDecisionEvidence(decisionId: string): Promise<DecisionEvidence> {
  const detail = await getQuantDecision(decisionId)
  const [rule, run, orders] = await Promise.all([
    getQuantRule(detail.decision.ruleId),
    getQuantRun(detail.decision.runId),
    getDecisionOrders(detail.decision),
  ])
  const orderDetails = await Promise.all(orders.map((order) => getTradeOrderDetail(order.orderId)))
  return { detail, rule, run, orders: orderDetails }
}
