<script setup lang="ts">
import StatusTag from '@/components/common/StatusTag.vue'
import type { AuditRule } from '@/types/audit'

defineProps<{ rules: AuditRule[] }>()
</script>

<template>
  <el-table :data="rules" border stripe row-key="ruleCode">
    <el-table-column prop="ruleCode" label="规则编码" min-width="220" />
    <el-table-column prop="ruleName" label="规则名称" min-width="220" />
    <el-table-column label="严重度" width="120" align="center">
      <template #default="{ row }"><StatusTag :status="row.severity" /></template>
    </el-table-column>
    <el-table-column prop="entityType" label="审计实体" min-width="180" />
    <el-table-column label="状态" width="110" align="center">
      <template #default="{ row }">
        <el-tag :type="row.enabled ? 'success' : 'info'">{{ row.enabled ? '已启用' : '已停用' }}</el-tag>
      </template>
    </el-table-column>
  </el-table>
</template>
