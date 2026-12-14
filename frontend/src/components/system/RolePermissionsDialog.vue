<script setup lang="ts">
import { ref, watch } from 'vue'

import type { SystemPermission, SystemRole } from '@/api/system'

const props = defineProps<{ modelValue: boolean; role: SystemRole | null; permissions: SystemPermission[]; loading?: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; submit: [number[]] }>()
const selected = ref<number[]>([])
watch(() => [props.modelValue, props.role?.id], () => {
  if (props.modelValue) selected.value = [...(props.role?.permissionIds ?? [])]
})
</script>

<template>
  <el-dialog :model-value="modelValue" title="分配角色权限" width="680px" :close-on-click-modal="false" @update:model-value="emit('update:modelValue', $event)">
    <p v-if="role" class="dialog-subtitle">{{ role.roleName }}（{{ role.roleCode }}）</p>
    <el-checkbox-group v-model="selected" class="permission-grid">
      <el-checkbox v-for="permission in permissions" :key="permission.id" :value="permission.id" :disabled="loading">
        <span>{{ permission.permName }}</span><small class="entry-id">{{ permission.permCode }}</small>
      </el-checkbox>
    </el-checkbox-group>
    <template #footer><el-button :disabled="loading" @click="emit('update:modelValue', false)">取消</el-button><el-button type="primary" :loading="loading" @click="emit('submit', [...selected])">保存权限</el-button></template>
  </el-dialog>
</template>
