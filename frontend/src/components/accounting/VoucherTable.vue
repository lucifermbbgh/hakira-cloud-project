<script setup lang="ts">
import type { EntryAction, JournalEntry } from '@/api/entry'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { availableEntryActions, entryActionMeta } from '@/utils/entryActions'
import { formatDate } from '@/utils/formatDate'

defineProps<{
  items: JournalEntry[]
  loading?: boolean
  actingId?: string
}>()

const emit = defineEmits<{
  detail: [entry: JournalEntry]
  action: [entry: JournalEntry, action: EntryAction]
}>()
</script>

<template>
  <el-table :data="items" v-loading="loading" row-key="entryId" stripe>
    <el-table-column label="凭证号" min-width="150" fixed="left">
      <template #default="{ row }">
        <el-button link type="primary" class="voucher-link" @click="emit('detail', row)">{{ row.voucherNo || '--' }}</el-button>
      </template>
    </el-table-column>
    <el-table-column label="日期" width="110">
      <template #default="{ row }">{{ formatDate(row.entryDate) }}</template>
    </el-table-column>
    <el-table-column prop="description" label="摘要" min-width="200" show-overflow-tooltip />
    <el-table-column label="借方合计" min-width="125" align="right">
      <template #default="{ row }"><MoneyText :value="row.totalDebit" /></template>
    </el-table-column>
    <el-table-column label="贷方合计" min-width="125" align="right">
      <template #default="{ row }"><MoneyText :value="row.totalCredit" /></template>
    </el-table-column>
    <el-table-column label="状态" width="90" align="center">
      <template #default="{ row }"><StatusTag :status="row.status" /></template>
    </el-table-column>
    <el-table-column label="操作" min-width="210" fixed="right">
      <template #default="{ row }">
        <div class="table-actions">
          <el-button link type="primary" @click="emit('detail', row)">详情</el-button>
          <el-button
            v-for="action in availableEntryActions(row.status)"
            :key="action"
            link
            :type="entryActionMeta[action].danger ? 'danger' : 'primary'"
            :disabled="!row.entryId || Boolean(actingId)"
            :loading="actingId === row.entryId"
            @click="emit('action', row, action)"
          >{{ entryActionMeta[action].label }}</el-button>
        </div>
      </template>
    </el-table-column>
    <template #empty><el-empty description="没有符合条件的凭证" :image-size="90" /></template>
  </el-table>
</template>
