<script setup lang="ts">
import StatusTag from '@/components/common/StatusTag.vue'
import type { ReconciliationRun } from '@/types/task'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ runs: ReconciliationRun[]; selectedRunId?: string }>()
const emit = defineEmits<{ select: [run: ReconciliationRun] }>()

function rowClass({ row }: { row: ReconciliationRun }): string {
  return row.runId === props.selectedRunId ? 'is-selected-run' : ''
}
</script>

<template>
  <el-table :data="runs" border stripe row-key="runId" :row-class-name="rowClass">
    <el-table-column prop="runId" label="运行 ID" min-width="220">
      <template #default="{ row }"><span class="entry-id">{{ row.runId || '--' }}</span></template>
    </el-table-column>
    <el-table-column label="开始时间" min-width="180">
      <template #default="{ row }">{{ formatDateTime(row.startTime) }}</template>
    </el-table-column>
    <el-table-column label="结束时间" min-width="180">
      <template #default="{ row }">{{ formatDateTime(row.endTime) }}</template>
    </el-table-column>
    <el-table-column prop="ruleCount" label="规则数" width="90" align="right" />
    <el-table-column prop="hitCount" label="命中数" width="90" align="right" />
    <el-table-column label="状态" width="110" align="center">
      <template #default="{ row }"><StatusTag :status="row.status" /></template>
    </el-table-column>
    <el-table-column label="操作" width="110" fixed="right" align="center">
      <template #default="{ row }"><el-button type="primary" link @click="emit('select', row)">查看结果</el-button></template>
    </el-table-column>
  </el-table>
</template>
