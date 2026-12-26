import Decimal from 'decimal.js'
import dayjs from 'dayjs'

export function formatAmount(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === '') return '--'
  try {
    const amount = new Decimal(value)
    if (!amount.isFinite()) return '--'
    return amount.toFixed(2).replace(/\B(?=(\d{3})+(?!\d))/g, ',')
  } catch {
    return '--'
  }
}

export function formatDateTime(value: string | null | undefined): string {
  if (!value) return '--'
  const date = dayjs(value)
  return date.isValid() ? date.format('YYYY-MM-DD HH:mm:ss') : value
}

export function formatPercent(value: number | null | undefined, digits = 2): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '--'
  return `${(value * 100).toFixed(digits)}%`
}

export function formatNumber(value: number | null | undefined, digits = 2): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '--'
  return value.toLocaleString('zh-CN', { maximumFractionDigits: digits })
}
