import dayjs from 'dayjs'
import Decimal from 'decimal.js'

import { formatAmount, formatDateTime } from '@/utils/format'

import type { MoneyValue } from './api'

export { formatAmount, formatDateTime }

export const DEFAULT_PERIOD = '202612'

export function formatDate(value: string | null | undefined): string {
  if (!value) return '--'
  const date = dayjs(value)
  return date.isValid() ? date.format('YYYY-MM-DD') : value
}

export function formatPeriod(value: string | null | undefined): string {
  if (!value) return '--'
  return value.length === 6 ? `${value.slice(0, 4)}-${value.slice(4)}` : value
}

export function formatSignedAmount(value: MoneyValue | undefined): string {
  if (value === null || value === undefined || value === '') return '--'
  try {
    const amount = new Decimal(value)
    if (!amount.isFinite()) return '--'
    return `${amount.isPositive() && !amount.isZero() ? '+' : ''}${formatAmount(amount.toString())}`
  } catch {
    return '--'
  }
}

export function errorMessage(reason: unknown): string {
  return reason instanceof Error ? reason.message : '无法连接网关，请稍后重试'
}

export function entryStatusLabel(status: string): string {
  const labels: Record<string, string> = {
    DRAFT: '草稿', PENDING: '待审核', POSTED: '已入账', BOOKED: '已入账',
    REVERSED: '已冲销', VOID: '已作废', REJECTED: '已驳回',
  }
  return labels[status.toUpperCase()] || status || '状态未知'
}

export function reportTypeLabel(type: string): string {
  const labels: Record<string, string> = {
    'balance-sheet': '资产负债表', 'income-statement': '利润表', 'cash-flow': '现金流量表',
  }
  return labels[type] || type || '未知报表'
}

export function reconciliationStatusLabel(status: string): string {
  const labels: Record<string, string> = {
    PASS: '通过', FAIL: '存在差异', HIT: '发现差异', SUCCESS: '已完成',
    DONE: '已完成', RUNNING: '运行中', FAILED: '运行失败', ERROR: '运行异常',
  }
  return labels[status.toUpperCase()] || status || '状态未知'
}
