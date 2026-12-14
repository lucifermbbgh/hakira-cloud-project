import { describe, expect, it } from 'vitest'

import type { VoucherLineDraft } from '@/types/accounting'
import { getVoucherTotals, validateVoucherLines } from '@/utils/voucherValidation'

function line(debit: string, credit: string): VoucherLineDraft {
  return {
    accountCode: '1001', accountName: '库存现金', description: '测试',
    debitAmount: debit, creditAmount: credit, aux: [],
  }
}

describe('凭证借贷校验', () => {
  it('接受精确平衡的两行分录', () => {
    const lines = [line('0.10', '0.00'), line('0.00', '0.10')]
    expect(validateVoucherLines(lines)).toBe('')
    expect(getVoucherTotals(lines)).toEqual({ debit: '0.10', credit: '0.10', balanced: true, valid: true })
  })

  it('拒绝借贷不平衡', () => {
    expect(validateVoucherLines([line('100', '0'), line('0', '99.99')])).toContain('不平衡')
  })

  it('拒绝同一行同时借贷及零金额', () => {
    expect(validateVoucherLines([line('100', '100'), line('0', '200')])).toContain('不能同时大于零')
    expect(validateVoucherLines([line('0', '0'), line('0', '0')])).toContain('不能同时为零')
  })

  it('拒绝非法金额和缺失科目', () => {
    expect(validateVoucherLines([line('abc', '0'), line('0', '100')])).toContain('格式不正确')
    const missing = line('100', '0')
    missing.accountCode = ''
    expect(validateVoucherLines([missing, line('0', '100')])).toContain('请选择会计科目')
  })
})
