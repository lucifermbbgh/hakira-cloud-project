<script setup lang="ts">
import StatusTag from '@/components/common/StatusTag.vue'
import type { ReconciliationResult } from '@/types/task'
import { formatDateTime } from '@/utils/formatDateTime'

defineProps<{ results: ReconciliationResult[] }>()
</script>

<template>
  <el-table :data="results" border stripe row-key="ruleCode">
    <el-table-column prop="ruleCode" label="规则编码" width="120" />
    <el-table-column prop="ruleName" label="规则名称" min-width="210" />
    <el-table-column label="状态" width="110" align="center">
      <template #default="{ row }"><StatusTag :status="row.status" /></template>
    </el-table-column>
    <el-table-column prop="hitCount" label="命中数" width="100" align="right" />
    <el-table-column prop="detail" label="规则结果" min-width="260" show-overflow-tooltip />
    <el-table-column label="生成时间" min-width="180">
      <template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template>
    </el-table-column>
  </el-table>
</template>
