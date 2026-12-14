import Decimal from 'decimal.js'

import type { VoucherLineDraft } from '@/types/accounting'

export interface VoucherTotals {
  debit: string
  credit: string
  balanced: boolean
  valid: boolean
}

function decimalValue(value: string): Decimal | null {
  if (!value || !value.trim()) return new Decimal(0)
  try {
    const parsed = new Decimal(value)
    return parsed.isFinite() ? parsed : null
  } catch {
    return null
  }
}

export function getVoucherTotals(lines: VoucherLineDraft[]): VoucherTotals {
  let debit = new Decimal(0)
  let credit = new Decimal(0)
  let valid = true
  for (const line of lines) {
    const lineDebit = decimalValue(line.debitAmount)
    const lineCredit = decimalValue(line.creditAmount)
    if (!lineDebit || !lineCredit) {
      valid = false
      continue
    }
    debit = debit.plus(lineDebit)
    credit = credit.plus(lineCredit)
  }
  return {
    debit: debit.toFixed(2),
    credit: credit.toFixed(2),
    balanced: valid && debit.equals(credit),
    valid,
  }
}

export function validateVoucherLines(lines: VoucherLineDraft[]): string {
  if (lines.length < 2) return '凭证至少需要两行分录'
  for (const [index, line] of lines.entries()) {
    const row = index + 1
    if (!line.accountCode) return `第 ${row} 行请选择会计科目`
    const debit = decimalValue(line.debitAmount)
    const credit = decimalValue(line.creditAmount)
    if (!debit || !credit) return `第 ${row} 行金额格式不正确`
    if (debit.isNegative() || credit.isNegative()) return `第 ${row} 行金额不能为负数`
    if (debit.isZero() && credit.isZero()) return `第 ${row} 行借贷金额不能同时为零`
    if (debit.gt(0) && credit.gt(0)) return `第 ${row} 行借贷金额不能同时大于零`
  }
  const totals = getVoucherTotals(lines)
  if (!totals.valid || !totals.balanced) return '借贷金额不平衡，请检查分录'
  if (new Decimal(totals.debit).isZero()) return '凭证合计金额不能为零'
  return ''
}
