<script setup lang="ts">
import type { LedgerEntryItem } from '@/api/report'
import MoneyText from '@/components/common/MoneyText.vue'
import { formatDate } from '@/utils/formatDate'

defineProps<{ items: LedgerEntryItem[] }>()
</script>

<template>
  <el-table :data="items" stripe border>
    <el-table-column prop="voucherNo" label="凭证号" min-width="160" />
    <el-table-column label="日期" width="125">
      <template #default="{ row }">{{ formatDate(row.entryDate) }}</template>
    </el-table-column>
    <el-table-column prop="description" label="摘要" min-width="280" show-overflow-tooltip />
    <el-table-column label="借方金额" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.debitAmount" /></template>
    </el-table-column>
    <el-table-column label="贷方金额" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.creditAmount" /></template>
    </el-table-column>
    <template #empty><el-empty description="当前期间没有账簿记录" :image-size="80" /></template>
  </el-table>
</template>
