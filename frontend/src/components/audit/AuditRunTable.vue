<script setup lang="ts">
import StatusTag from '@/components/common/StatusTag.vue'
import type { AuditRun } from '@/types/audit'
import { formatDateTime } from '@/utils/formatDateTime'

defineProps<{ runs: AuditRun[] }>()
</script>

<template>
  <el-table :data="runs" border stripe row-key="runId">
    <el-table-column prop="runId" label="跑批 ID" min-width="205">
      <template #default="{ row }"><span class="entry-id">{{ row.runId || '--' }}</span></template>
    </el-table-column>
    <el-table-column label="开始时间" min-width="170">
      <template #default="{ row }">{{ formatDateTime(row.startTime) }}</template>
    </el-table-column>
    <el-table-column label="结束时间" min-width="170">
      <template #default="{ row }">{{ formatDateTime(row.endTime) }}</template>
    </el-table-column>
    <el-table-column prop="ruleCount" label="规则数" width="90" align="right" />
    <el-table-column prop="hitCount" label="命中数" width="90" align="right" />
    <el-table-column prop="newCount" label="新增数" width="90" align="right" />
    <el-table-column label="状态" width="110" align="center">
      <template #default="{ row }"><StatusTag :status="row.status" /></template>
    </el-table-column>
    <el-table-column label="错误信息" min-width="180" show-overflow-tooltip>
      <template #default="{ row }">{{ row.errorMsg || '--' }}</template>
    </el-table-column>
  </el-table>
</template>
