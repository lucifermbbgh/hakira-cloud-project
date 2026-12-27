<script setup lang="ts">
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveRecordTable } from '@/components/archive/ui'

import type { LedgerEntryItem } from '../api'
import { formatAmount, formatDate } from '../format'

defineProps<{ items: LedgerEntryItem[]; emptyText?: string }>()

const columns: ArchiveRecordColumn<LedgerEntryItem>[] = [
  { key: 'voucher', label: '凭证与摘要', width: '42%' },
  { key: 'entryDate', label: '日期', value: (row) => formatDate(row.entryDate) },
  { key: 'debitAmount', label: '借方金额', align: 'right' },
  { key: 'creditAmount', label: '贷方金额', align: 'right' },
]
</script>

<template>
  <ArchiveRecordTable :rows="items" :columns="columns" row-key="lineNumber" :empty-text="emptyText || '当前期间没有账簿分录'">
    <template #cell-voucher="{ row }"><div class="accounting-record-primary"><strong>{{ row.voucherNo || '未编号凭证' }}</strong><span>{{ row.description || '未填写摘要' }}</span></div></template>
    <template #cell-debitAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.debitAmount) }}</span></template>
    <template #cell-creditAmount="{ row }"><span class="accounting-money">{{ formatAmount(row.creditAmount) }}</span></template>
  </ArchiveRecordTable>
</template>
