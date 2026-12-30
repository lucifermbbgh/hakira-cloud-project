import type { HumanGlossary } from '@/api/human'

export function glossaryLabel(glossary: HumanGlossary | undefined, category: string, code: string | null | undefined, fallback = '未提供中文说明'): string {
  if (!code) return '未提供'
  const terms = glossary?.[category]
  if (!Array.isArray(terms)) return fallback
  return terms.find((item) => item.code === code)?.label ?? fallback
}
