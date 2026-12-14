<script setup lang="ts">
import StatusTag from '@/components/common/StatusTag.vue'
import type { AuditFinding } from '@/types/audit'
import { formatDateTime } from '@/utils/formatDateTime'

defineProps<{ findings: AuditFinding[]; ackLoading?: boolean }>()
const emit = defineEmits<{ ack: [finding: AuditFinding] }>()
</script>

<template>
  <el-table :data="findings" border stripe row-key="findingId">
    <el-table-column label="规则" min-width="220">
      <template #default="{ row }">
        <div class="subject-cell"><strong>{{ row.ruleCode || '--' }}</strong><span>{{ row.ruleName || '--' }}</span></div>
      </template>
    </el-table-column>
    <el-table-column label="严重度" width="115" align="center">
      <template #default="{ row }"><StatusTag :status="row.severity" /></template>
    </el-table-column>
    <el-table-column label="审计实体" min-width="200">
      <template #default="{ row }">
        <div class="subject-cell"><span>{{ row.entityType || '--' }}</span><strong class="entry-id">{{ row.entityId || '--' }}</strong></div>
      </template>
    </el-table-column>
    <el-table-column prop="detail" label="命中详情" min-width="280" show-overflow-tooltip />
    <el-table-column label="最近命中" min-width="170">
      <template #default="{ row }">{{ formatDateTime(row.lastSeen) }}</template>
    </el-table-column>
    <el-table-column label="状态" width="140" align="center">
      <template #default="{ row }"><StatusTag :status="row.status" /></template>
    </el-table-column>
    <el-table-column label="操作" width="100" fixed="right" align="center">
      <template #default="{ row }">
        <el-button v-if="row.status === 'OPEN'" type="primary" link :disabled="ackLoading" @click="emit('ack', row)">处置</el-button>
        <span v-else class="text-muted">--</span>
      </template>
    </el-table-column>
  </el-table>
</template>
