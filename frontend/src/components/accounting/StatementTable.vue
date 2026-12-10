<script setup lang="ts">
import type { BalanceSheetItem } from '@/api/report'
import MoneyText from '@/components/common/MoneyText.vue'

defineProps<{ items: BalanceSheetItem[] }>()
</script>

<template>
  <el-table :data="items" stripe>
    <el-table-column prop="subjectCode" label="科目代码" width="120" />
    <el-table-column prop="subjectName" label="报表项目" min-width="180" />
    <el-table-column label="期末金额" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.amount" /></template>
    </el-table-column>
    <template #empty><el-empty description="暂无项目" :image-size="60" /></template>
  </el-table>
</template>
