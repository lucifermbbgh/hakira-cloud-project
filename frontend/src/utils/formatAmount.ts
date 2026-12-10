import Decimal from 'decimal.js'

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

export function sumAmounts(values: Array<string | number | null | undefined>): string {
  return values
    .reduce((total, value) => total.plus(value || 0), new Decimal(0))
    .toFixed(2)
}

export function amountsEqual(
  left: string | number | null | undefined,
  right: string | number | null | undefined,
): boolean {
  try {
    return new Decimal(left || 0).equals(new Decimal(right || 0))
  } catch {
    return false
  }
}
