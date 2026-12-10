import { describe, expect, it } from 'vitest'

import { amountsEqual, formatAmount, sumAmounts } from '@/utils/formatAmount'

describe('formatAmount', () => {
  it('按千分位和两位小数展示金额', () => {
    expect(formatAmount('1234567.8')).toBe('1,234,567.80')
    expect(formatAmount(-9876.5)).toBe('-9,876.50')
    expect(formatAmount(0)).toBe('0.00')
  })

  it('对空值与非法金额显示占位', () => {
    expect(formatAmount(null)).toBe('--')
    expect(formatAmount('not-a-number')).toBe('--')
  })

  it('使用十进制计算合计并比较金额', () => {
    expect(sumAmounts(['0.10', '0.20', null])).toBe('0.30')
    expect(amountsEqual('100.00', 100)).toBe(true)
    expect(amountsEqual('0.00', null)).toBe(true)
  })
})
