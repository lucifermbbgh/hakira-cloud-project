import type { QuantIndustry, QuantMetric } from '@/api/quant'
import { formatAmount } from '@/utils/formatAmount'
import { formatPercent } from '@/utils/formatPercent'

export interface QuantIndustryNode extends QuantIndustry {
  children: QuantIndustryNode[]
  unassigned?: boolean
}

export function buildIndustryTree(industries: QuantIndustry[]): QuantIndustryNode[] {
  const nodes = new Map<string, QuantIndustryNode>()
  for (const industry of industries) nodes.set(industry.industryCode, { ...industry, children: [] })
  const roots: QuantIndustryNode[] = []
  for (const industry of industries) {
    const node = nodes.get(industry.industryCode)
    if (!node) continue
    const parent = industry.parentCode ? nodes.get(industry.parentCode) : undefined
    if (parent && parent !== node) parent.children.push(node)
    else {
      if (industry.parentCode) node.unassigned = true
      roots.push(node)
    }
  }
  return roots
}

export function metricNumber(value: number | null | undefined, unit?: string): string {
  if (value === null || value === undefined || !Number.isFinite(value)) return '--'
  if (unit === 'CNY') {
    if (Math.abs(value) >= 100_000_000) return `${(value / 100_000_000).toFixed(2)} 亿`
    if (Math.abs(value) >= 10_000) return `${(value / 10_000).toFixed(2)} 万`
  }
  return value.toLocaleString('zh-CN', { maximumFractionDigits: 6 })
}

export function formatQuantMetricValue(metric: QuantMetric | undefined, value: number | null | undefined): string {
  if (value === null || value === undefined) return '未提供'
  if (metric?.unit === 'ratio') return formatPercent(value, 4)
  if (metric?.unit === 'CNY') return formatAmount(value)
  return metricNumber(value, metric?.unit)
}

export function metricDirectionLabel(direction: string | undefined): string {
  const labels: Record<string, string> = { HIGHER: '越高越优', LOWER: '越低越优', NEUTRAL: '中性区间评分' }
  return direction ? labels[direction] ?? direction : '未提供'
}
