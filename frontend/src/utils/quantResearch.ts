import type { QuantIndustry } from '@/api/quant'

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
