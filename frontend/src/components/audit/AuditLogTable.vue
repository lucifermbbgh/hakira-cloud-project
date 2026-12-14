<script setup lang="ts">
import type { AuditLog } from '@/api/audit'
import { formatDateTime } from '@/utils/formatDateTime'

defineProps<{ logs: AuditLog[] }>()
</script>

<template>
  <el-table :data="logs" border stripe row-key="logId">
    <el-table-column prop="logId" label="日志 ID" width="100" align="right" />
    <el-table-column label="操作时间" min-width="170">
      <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
    </el-table-column>
    <el-table-column prop="operation" label="操作" min-width="190" />
    <el-table-column prop="operator" label="操作人" width="120" />
    <el-table-column label="审计实体" min-width="215">
      <template #default="{ row }">
        <div class="subject-cell"><span>{{ row.entityType || '--' }}</span><strong class="entry-id">{{ row.entityId || '--' }}</strong></div>
      </template>
    </el-table-column>
    <el-table-column prop="detail" label="操作详情" min-width="330" show-overflow-tooltip />
  </el-table>
</template>
