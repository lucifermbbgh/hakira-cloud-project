<script setup lang="ts">
import { ref, watch } from 'vue'

import type { AuditAckStatus, AuditFinding } from '@/types/audit'

const props = defineProps<{
  modelValue: boolean
  finding: AuditFinding | null
  loading?: boolean
}>()
const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  submit: [payload: { status: AuditAckStatus; note: string }]
}>()
const status = ref<AuditAckStatus>('RESOLVED')
const note = ref('')

watch(() => [props.modelValue, props.finding?.findingId], () => {
  if (props.modelValue) {
    status.value = 'RESOLVED'
    note.value = ''
  }
})
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="处置审计命中"
    width="520px"
    :close-on-click-modal="false"
    :close-on-press-escape="!loading"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div v-if="finding" class="ack-finding-summary">
      <strong>{{ finding.ruleName || finding.ruleCode }}</strong>
      <span>{{ finding.entityType }} · {{ finding.entityId }}</span>
      <p>{{ finding.detail || '--' }}</p>
    </div>
    <el-form label-position="top">
      <el-form-item label="处置状态" required>
        <el-select v-model="status" :disabled="loading" style="width: 100%">
          <el-option label="已确认" value="ACK" />
          <el-option label="误报" value="FALSE_POSITIVE" />
          <el-option label="已解决" value="RESOLVED" />
        </el-select>
      </el-form-item>
      <el-form-item label="处置备注">
        <el-input v-model="note" type="textarea" :rows="4" :disabled="loading" placeholder="记录判断依据或处理结果（可选）" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="loading" @click="emit('update:modelValue', false)">取消</el-button>
      <el-button type="primary" :loading="loading" @click="emit('submit', { status, note })">确认处置</el-button>
    </template>
  </el-dialog>
</template>
