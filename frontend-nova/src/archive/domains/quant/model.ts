import type { ArchiveDetailItem } from '@/archive/contracts'
import type { QuantResultItem, QuantRuleItem } from '@/api/quant'
import { formatAmount, formatNumber, formatPercent } from '@/utils/format'

export function moneyText(value: string | number | null | undefined, signed = false): string {
  const formatted = formatAmount(value)
  if (formatted === '--') return '--'
  const numeric = Number(value)
  const sign = signed && Number.isFinite(numeric) && numeric > 0 ? '+' : ''
  return `${sign}¥ ${formatted}`
}

export function tradeDateText(value: string | null | undefined): string {
  if (!value) return '--'
  return value.length >= 10 ? value.slice(0, 10) : value
}

export function ruleTypeText(value: string): string {
  if (value === 'TRIGGER') return '触发筛选'
  if (value === 'SCORE') return '加权评分'
  return value || '未标注类型'
}

export function logicText(value: string | null | undefined): string {
  if (value === 'AND') return '全部条件同时满足'
  if (value === 'OR') return '任一条件满足'
  return value || '未提供组合逻辑'
}

export function directionText(value: string | null | undefined): string {
  if (value === 'HIGHER') return '越高越好'
  if (value === 'LOWER') return '越低越好'
  if (value === 'NEUTRAL') return '中性区间'
  return value || '未标注方向'
}

export function unitText(value: string | null | undefined): string {
  if (value === 'ratio') return '比例'
  if (value === 'CNY') return '人民币元'
  if (value === 'point') return '点'
  return value || '无单位'
}

export function conditionText(item: QuantRuleItem | QuantResultItem): string {
  const operator = item.operator || ''
  if (!operator && item.threshold1 === undefined && item.threshold2 === undefined) return '未设触发阈值'
  const labels: Record<string, string> = {
    '>': '大于', '>=': '大于等于', '<': '小于', '<=': '小于等于', '=': '等于', '==': '等于', '!=': '不等于',
  }
  if (operator.toUpperCase() === 'BETWEEN' || item.threshold2 !== undefined) {
    return `介于 ${formatNumber(item.threshold1, 6)} 与 ${formatNumber(item.threshold2, 6)} 之间`
  }
  return `${labels[operator] || operator || '阈值'} ${formatNumber(item.threshold1, 6)}`
}

export function sideText(value: string | null | undefined): string {
  if (value === 'BUY') return '买入'
  if (value === 'SELL') return '卖出'
  return value || '未标注方向'
}

export function executionPolicyText(value: string | null | undefined): string {
  if (value === 'NEXT_OPEN') return '次一交易日开盘执行'
  if (value === 'NEXT_CLOSE') return '次一交易日收盘执行'
  return value || '未提供执行口径'
}

const exitPolicyLabels: Record<string, string> = {
  takeProfitNetPct: '费后止盈阈值',
  takeProfitPct: '止盈阈值',
  stopLossPct: '止损阈值',
  maxHoldDays: '最长持有时间',
  stopRule: '止损判定方式',
  timeExit: '到期退出方式',
}

export function exitPolicyText(key: string, value: unknown): string {
  if (value === null || value === undefined || value === '') return '未设置'
  if (['takeProfitNetPct', 'takeProfitPct', 'stopLossPct'].includes(key) && typeof value === 'number') return formatPercent(value)
  if (key === 'maxHoldDays') return `${String(value)} 个交易日`
  if (value === 'T+1_OPEN_GAP_OR_INTRADAY') return '次一交易日按开盘缺口或盘中价格判定止损'
  if (value === 'T+1_CLOSE') return '次一交易日收盘退出'
  if (typeof value === 'object') return JSON.stringify(value)
  return String(value)
}

export function exitPolicyDetails(policy: Record<string, unknown>): ArchiveDetailItem[] {
  const entries = Object.entries(policy)
  if (!entries.length) return [{ label: '退出策略', value: '未记录退出策略参数' }]
  return entries.map(([key, value]) => ({ label: exitPolicyLabels[key] || key, value: exitPolicyText(key, value) }))
}

export function pnlTone(value: number | null | undefined): 'success' | 'danger' | 'neutral' {
  if (value === null || value === undefined || value === 0) return 'neutral'
  return value > 0 ? 'success' : 'danger'
}
