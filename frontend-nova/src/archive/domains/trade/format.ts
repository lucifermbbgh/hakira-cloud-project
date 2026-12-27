import dayjs from 'dayjs'
import Decimal from 'decimal.js'

import { formatAmount, formatNumber, formatPercent } from '@/utils/format'
import type { StrategyDecision, TradeFill, TradeOrder } from '@/archive/domains/trade/model'

export { formatAmount, formatNumber, formatPercent }

const statusLabels: Record<string, string> = {
  ACTIVE: '生效中', ACKED: '已确认', BACKTEST: '历史回测', BUY: '买入', CANCELLED: '已取消', CLOSED: '已闭环',
  CONFIRMED: '待执行', DAY: '当日有效', DONE: '已完成', DRAFT: '待确认', EXPIRED: '已过期',
  FAILED: '失败', FILLED: '已成交', GTC: '撤销前有效', HIGH: '高风险', INACTIVE: '已停用',
  LIMIT: '限价', LIMIT_DOWN: '跌停', LIMIT_UP: '涨停', MARKET: '市价', MEDIUM: '中风险',
  NEW: '新建', NORMAL: '正常', OPEN: '待处理', PAPER: '模拟盘', PARTIALLY_FILLED: '部分成交',
  PENDING: '等待中', REJECTED: '已拒绝', RUNNING: '运行中', SELL: '卖出', SUCCESS: '成功',
}

const eventLabels: Record<string, string> = {
  BUY: '买入决策', SELL: '卖出决策', REBALANCE: '组合调仓', SIGNAL: '策略信号',
  ORDER_CREATED: '创建委托', ORDER_UPDATED: '修改委托', ORDER_CANCELLED: '撤销委托',
  ORDER_EXECUTED: '执行委托', RISK_ALERT: '触发风控', POSITION_UNLOCKED: '持仓解锁',
}

const ruleLabels: Record<string, string> = {
  SINGLE_POSITION_WEIGHT: '单一标的仓位上限', POSITION_WEIGHT: '标的仓位限额',
  CONCENTRATION: '持仓集中度', SECTOR_CONCENTRATION: '行业集中度',
  CASH_RATIO: '现金比例', MAX_DRAWDOWN: '最大回撤', TURNOVER: '换手率限额',
}

const fieldLabels: Record<string, string> = {
  code: '标的代码', name: '标的名称', side: '方向', qty: '数量', quantity: '数量', price: '价格',
  amount: '金额', reason: '原因', signal: '信号', status: '状态', weight: '权重',
  targetWeight: '目标权重', tradeDate: '交易日期', date: '日期', strategy: '策略',
}

export function money(value: string | number | null | undefined): string {
  const formatted = formatAmount(value)
  return formatted === '--' ? formatted : `¥${formatted}`
}

export function quantity(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === '') return '--'
  const numeric = Number(value)
  return Number.isFinite(numeric) ? numeric.toLocaleString('zh-CN', { maximumFractionDigits: 4 }) : String(value)
}

export function date(value: string | null | undefined): string {
  if (!value) return '--'
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD') : value
}

export function dateTime(value: string | null | undefined): string {
  if (!value) return '--'
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format('YYYY-MM-DD HH:mm:ss') : value
}

export function statusLabel(value: string | null | undefined): string {
  if (!value) return '未知'
  return statusLabels[value.toUpperCase()] ?? value
}

export function instrumentName(name: string | null | undefined, code: string): string {
  return name?.trim() || (code ? `标的 ${code}` : '未命名标的')
}

export function strategyName(run: { label?: string; strategy?: string }): string {
  return run.label?.trim() || run.strategy?.trim() || '未命名策略'
}

export function orderAmount(order: TradeOrder): string | null {
  if (order.price === null || order.qty === null) return null
  try {
    const price = new Decimal(order.price)
    const qty = new Decimal(order.qty)
    if (!price.isFinite() || !qty.isFinite()) return null
    return price.mul(qty).toFixed(2)
  } catch {
    return null
  }
}

export function orderHeadline(order: TradeOrder): string {
  return `${instrumentName(order.name, order.code)} · ${statusLabel(order.side)} ${quantity(order.qty)} · ${statusLabel(order.status)} · ${money(orderAmount(order))}`
}

export function fillHeadline(fill: TradeFill): string {
  return `${instrumentName(fill.name, fill.code)} · ${statusLabel(fill.side)} ${quantity(fill.qty)} × ${money(fill.price)} · ${dateTime(`${fill.tradeDate} ${fill.tradeTime}`.trim())}`
}

export function strategyFillHeadline(fill: { name?: string; code: string; side: string; qty: string | null; price: string | null; tradeDate: string; time: string }): string {
  return `${instrumentName(fill.name, fill.code)} · ${statusLabel(fill.side)} ${quantity(fill.qty)} × ${money(fill.price)} · ${dateTime(`${fill.tradeDate} ${fill.time}`.trim())}`
}

export function eventLabel(value: string): string {
  return eventLabels[value] ?? statusLabel(value)
}

export function ruleLabel(value: string): string {
  return ruleLabels[value] ?? value.replaceAll('_', ' ').toLocaleLowerCase()
}

export function decisionText(decision: StrategyDecision): string {
  const detail = decision.detail
  if (detail === null || detail === undefined || detail === '') return '本次运行未记录补充说明'
  if (typeof detail === 'string') return detail
  if (typeof detail !== 'object' || Array.isArray(detail)) return String(detail)
  const facts = Object.entries(detail as Record<string, unknown>)
    .filter(([, value]) => value !== null && value !== undefined && typeof value !== 'object')
    .map(([key, value]) => `${fieldLabels[key] ?? key}：${key === 'side' || key === 'status' ? statusLabel(String(value)) : String(value)}`)
  return facts.length ? facts.join(' · ') : '决策详情已归档，未提供可展示的标量字段'
}

export function recordFacts(record: Record<string, unknown>): { label: string; value: string }[] {
  return Object.entries(record)
    .filter(([, value]) => value !== null && value !== undefined && typeof value !== 'object')
    .map(([key, value]) => ({ label: fieldLabels[key] ?? key, value: String(value) }))
}
