<script setup lang="ts">
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDetailGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { formatDateTime, statusLabel } from './format'
import type { AuditRun } from './types'

defineProps<{ runs: AuditRun[]; emptyText?: string }>()

const columns: ArchiveRecordColumn<AuditRun>[] = [
  { key: 'startTime', label: '执行时间', width: '22%' },
  { key: 'status', label: '执行状态', width: '13%' },
  { key: 'ruleCount', label: '检查规则', align: 'right' },
  { key: 'hitCount', label: '异常命中', align: 'right' },
  { key: 'newCount', label: '本次新增', align: 'right' },
  { key: 'errorMsg', label: '异常说明', width: '25%' },
]
</script>

<template>
  <ArchiveRecordTable :rows="runs" :columns="columns" row-key="runId" expandable :empty-text="emptyText || '暂无审计跑批历史'">
    <template #cell-startTime="{ row }">
      <strong class="audit-archive-cell-primary">{{ formatDateTime(row.startTime) }}</strong>
      <span class="audit-archive-cell-secondary">结束于 {{ formatDateTime(row.endTime) }}</span>
    </template>
    <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="statusLabel(row.status)" /></template>
    <template #cell-ruleCount="{ row }">{{ row.ruleCount.toLocaleString('zh-CN') }} 条</template>
    <template #cell-hitCount="{ row }">{{ row.hitCount.toLocaleString('zh-CN') }} 条</template>
    <template #cell-newCount="{ row }">{{ row.newCount.toLocaleString('zh-CN') }} 条</template>
    <template #cell-errorMsg="{ row }">
      <span :class="row.errorMsg ? 'audit-archive-cell-primary' : 'audit-archive-cell-secondary'">{{ row.errorMsg || '本次执行未报告异常' }}</span>
    </template>
    <template #detail="{ row }">
      <p class="audit-archive-full-detail">{{ row.errorMsg || `${statusLabel(row.status)}：检查 ${row.ruleCount} 条规则，命中 ${row.hitCount} 条异常，其中新增 ${row.newCount} 条。` }}</p>
      <ArchiveDetailGrid :columns="2" :items="[
        { label: '开始时间', value: formatDateTime(row.startTime) },
        { label: '结束时间', value: formatDateTime(row.endTime) },
        { label: '执行状态', value: statusLabel(row.status) },
        { label: '异常说明', value: row.errorMsg || '无' },
      ]" />
      <ArchiveTechnicalId class="audit-archive-technical" label="跑批标识" :value="row.runId" />
    </template>
  </ArchiveRecordTable>
</template>
