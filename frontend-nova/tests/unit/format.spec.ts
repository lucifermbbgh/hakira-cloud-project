import { describe, expect, it } from 'vitest'

import { formatAmount, formatDateTime, formatNumber, formatPercent } from '@/utils/format'

describe('NOVA formatters', () => {
  it('formats decimal amounts without binary floating point artifacts', () => {
    expect(formatAmount('100000.10')).toBe('100,000.10')
    expect(formatAmount(0.1 + 0.2)).toBe('0.30')
  })

  it('preserves empty and invalid amounts as placeholders', () => {
    expect(formatAmount(null)).toBe('--')
    expect(formatAmount('not-a-number')).toBe('--')
  })

  it('formats ratio values as percentages', () => {
    expect(formatPercent(0.12345)).toBe('12.35%')
    expect(formatPercent(undefined)).toBe('--')
  })

  it('formats real datetime values', () => {
    expect(formatDateTime('2026-12-26T15:30:00')).toBe('2026-12-26 15:30:00')
    expect(formatDateTime('')).toBe('--')
  })

  it('formats numbers with bounded precision', () => {
    expect(formatNumber(81.9012345, 2)).toBe('81.9')
    expect(formatNumber(undefined, 2)).toBe('--')
  })
})
