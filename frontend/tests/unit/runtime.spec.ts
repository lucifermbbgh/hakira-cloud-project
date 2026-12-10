import { describe, expect, it } from 'vitest'

import { expectRecordArray, readAmount, readString } from '@/api/runtime'

describe('运行时响应适配', () => {
  it('兼容蛇形和驼峰字段', () => {
    const record = { account_id: 'SIM-001', cash_available: 1000.1 }
    expect(readString(record, 'accountId', 'account_id')).toBe('SIM-001')
    expect(readAmount(record, 'cashAvailable', 'cash_available')).toBe('1000.1')
  })

  it('拒绝不符合数组契约的响应', () => {
    expect(() => expectRecordArray({ items: [] })).toThrow('格式不正确')
  })

  it('将非法金额视为缺失而不是零', () => {
    expect(readAmount({ amount: 'abc' }, 'amount')).toBeNull()
  })
})
