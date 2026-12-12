<script setup lang="ts">
import { ref, watch } from 'vue'

import type { SystemRole, SystemUser } from '@/api/system'

const props = defineProps<{ modelValue: boolean; user: SystemUser | null; roles: SystemRole[]; loading?: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; submit: [number[]] }>()
const selected = ref<number[]>([])
watch(() => [props.modelValue, props.user?.id], () => {
  if (props.modelValue) selected.value = [...(props.user?.roleIds ?? [])]
})
</script>

<template>
  <el-dialog :model-value="modelValue" title="分配用户角色" width="480px" :close-on-click-modal="false" @update:model-value="emit('update:modelValue', $event)">
    <p v-if="user" class="dialog-subtitle">用户：{{ user.username }}</p>
    <el-checkbox-group v-model="selected" class="dialog-checkbox-list">
      <el-checkbox v-for="role in roles" :key="role.id" :value="role.id" :disabled="loading">{{ role.roleName }}（{{ role.roleCode }}）</el-checkbox>
    </el-checkbox-group>
    <template #footer><el-button :disabled="loading" @click="emit('update:modelValue', false)">取消</el-button><el-button type="primary" :loading="loading" @click="emit('submit', [...selected])">保存角色</el-button></template>
  </el-dialog>
</template>
