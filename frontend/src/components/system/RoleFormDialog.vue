<script setup lang="ts">
import { ref, watch } from 'vue'

import type { RolePayload, SystemRole } from '@/api/system'

const props = defineProps<{ modelValue: boolean; role: SystemRole | null; loading?: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; submit: [RolePayload] }>()
const form = ref<RolePayload>({ roleCode: '', roleName: '', status: 1, remark: '' })

watch(() => [props.modelValue, props.role?.id], () => {
  if (!props.modelValue) return
  form.value = props.role
    ? { roleCode: props.role.roleCode, roleName: props.role.roleName, status: props.role.status, remark: props.role.remark }
    : { roleCode: '', roleName: '', status: 1, remark: '' }
})
</script>

<template>
  <el-dialog :model-value="modelValue" :title="role ? '编辑角色' : '新建角色'" width="480px" :close-on-click-modal="false" @update:model-value="emit('update:modelValue', $event)">
    <el-form label-position="top">
      <el-form-item label="角色编码" required><el-input v-model="form.roleCode" :disabled="!!role || loading" placeholder="大写英文和下划线" /></el-form-item>
      <el-form-item label="角色名称" required><el-input v-model="form.roleName" :disabled="loading" /></el-form-item>
      <el-form-item label="启用状态"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" :disabled="loading" /></el-form-item>
      <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" :rows="3" :disabled="loading" /></el-form-item>
    </el-form>
    <template #footer><el-button :disabled="loading" @click="emit('update:modelValue', false)">取消</el-button><el-button type="primary" :loading="loading" @click="emit('submit', { ...form })">保存角色</el-button></template>
  </el-dialog>
</template>
