<script setup lang="ts">
import { ref, watch } from 'vue'

import type { ReportTemplateLine } from '@/api/report'

const props = defineProps<{ lines: ReportTemplateLine[]; saving?: boolean }>()
const emit = defineEmits<{ save: [lines: ReportTemplateLine[]] }>()
const draft = ref<ReportTemplateLine[]>([])

watch(() => props.lines, (lines) => {
  draft.value = lines.map((line) => ({ ...line }))
}, { immediate: true })

function submit(): void {
  emit('save', draft.value.map((line) => ({
    ...line,
    lineCode: line.lineCode.trim(),
    lineName: line.lineName.trim(),
    subjectCodes: line.subjectCodes.trim(),
  })))
}
</script>

<template>
  <el-alert title="保存将覆盖当前报表模板；多个科目编码请使用英文逗号分隔。" type="warning" show-icon :closable="false" class="page-notice" />
  <el-table :data="draft" border stripe row-key="lineCode" v-loading="saving">
    <el-table-column label="行编码" min-width="180">
      <template #default="{ row }"><span class="entry-id">{{ row.lineCode }}</span></template>
    </el-table-column>
    <el-table-column label="项目名称" min-width="200">
      <template #default="{ row }"><el-input v-model="row.lineName" :disabled="saving" /></template>
    </el-table-column>
    <el-table-column label="取数科目编码" min-width="260">
      <template #default="{ row }"><el-input v-model="row.subjectCodes" :disabled="saving" placeholder="例如 6001,6051" /></template>
    </el-table-column>
    <el-table-column label="排序" width="130" align="center">
      <template #default="{ row }"><el-input-number v-model="row.sort" :min="1" :disabled="saving" style="width: 110px" /></template>
    </el-table-column>
    <el-table-column label="启用" width="90" align="center">
      <template #default="{ row }"><el-switch v-model="row.status" :active-value="1" :inactive-value="0" :disabled="saving" /></template>
    </el-table-column>
  </el-table>
  <div class="template-editor-footer">
    <span class="text-muted">共 {{ draft.length }} 行 · 当前模板：利润表</span>
    <el-button type="primary" :loading="saving" @click="submit">保存模板</el-button>
  </div>
</template>
