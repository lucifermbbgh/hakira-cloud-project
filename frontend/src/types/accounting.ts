import type { AuxDimensionOption } from '@/api/dictionary'
import type { EntryLinePayload } from '@/api/entry'

export interface VoucherLineDraft {
  accountCode: string
  accountName: string
  description: string
  debitAmount: string
  creditAmount: string
  aux: Array<{ dimensionCode: string; valueCode: string }>
}

export interface VoucherFormDraft {
  voucherNo: string
  entryDate: string
  description: string
  draft: boolean
  entries: VoucherLineDraft[]
}

export function toEntryLinePayload(
  line: VoucherLineDraft,
  dimensions: AuxDimensionOption[],
): EntryLinePayload {
  const knownDimensions = new Map(dimensions.map((dimension) => [dimension.code, dimension]))
  return {
    accountCode: line.accountCode,
    accountName: line.accountName,
    description: line.description,
    debitAmount: line.debitAmount || '0.00',
    creditAmount: line.creditAmount || '0.00',
    aux: line.aux.filter((item) => {
      const dimension = knownDimensions.get(item.dimensionCode)
      return dimension?.values.some((value) => value.code === item.valueCode) ?? false
    }),
  }
}
