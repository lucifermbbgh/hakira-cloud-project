<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { createRole, deleteRole, getPermissions, getRoles, setRolePermissions, updateRole } from '@/api/system'
import type { RolePayload, SystemRole } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import RoleFormDialog from '@/components/system/RoleFormDialog.vue'
import RolePermissionsDialog from '@/components/system/RolePermissionsDialog.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const requestState = useRequest(async () => Promise.all([getRoles(), getPermissions()]).then(([roles, permissions]) => ({ roles, permissions })))
const roles = computed(() => requestState.data.value?.roles ?? [])
const permissions = computed(() => requestState.data.value?.permissions ?? [])
const formVisible = ref(false)
const permissionVisible = ref(false)
const selectedRole = ref<SystemRole | null>(null)
const saving = ref(false)

function openForm(role: SystemRole | null = null): void { selectedRole.value = role; formVisible.value = true }
function openPermissions(role: SystemRole): void { selectedRole.value = role; permissionVisible.value = true }
async function saveRole(payload: RolePayload): Promise<void> {
  if (!/^[A-Z][A-Z0-9_]*$/.test(payload.roleCode) || !payload.roleName.trim()) {
    ElMessage.warning('角色编码需为大写英文/数字/下划线，且角色名称不能为空')
    return
  }
  saving.value = true
  try {
    if (selectedRole.value) await updateRole(selectedRole.value.id, payload)
    else await createRole(payload)
    ElMessage.success('角色保存成功')
    formVisible.value = false
    await requestState.execute()
  } catch (reason) { ElMessage.error(getErrorMessage(reason)) } finally { saving.value = false }
}
async function savePermissions(permissionIds: number[]): Promise<void> {
  if (!selectedRole.value) return
  saving.value = true
  try {
    await setRolePermissions(selectedRole.value.id, permissionIds)
    ElMessage.success('角色权限保存成功')
    permissionVisible.value = false
    await requestState.execute()
  } catch (reason) { ElMessage.error(getErrorMessage(reason)) } finally { saving.value = false }
}
async function removeRole(role: SystemRole): Promise<void> {
  try { await ElMessageBox.confirm(`确定删除角色“${role.roleName}”吗？有用户时后端会拒绝删除。`, '删除角色', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    await deleteRole(role.id)
    ElMessage.success('角色删除成功')
    await requestState.execute()
  } catch (reason) { ElMessage.error(getErrorMessage(reason)) } finally { saving.value = false }
}
onMounted(requestState.execute)
</script>

<template>
  <section>
    <PageHeader title="角色与权限" description="维护角色基础信息、菜单/操作权限和用户数量">
      <template #extra><el-button type="primary" @click="openForm()">新建角色</el-button></template>
    </PageHeader>
    <el-card class="panel-card" shadow="never" v-loading="saving">
      <DataState :loading="requestState.loading.value && !requestState.data.value" :error="requestState.error.value" :empty="!roles.length && !requestState.loading.value && !requestState.error.value" empty-text="暂无角色" @retry="requestState.execute">
        <el-table :data="roles" border stripe row-key="id">
          <el-table-column prop="id" label="ID" width="70" align="right" />
          <el-table-column prop="roleCode" label="角色编码" min-width="150" />
          <el-table-column prop="roleName" label="角色名称" min-width="140" />
          <el-table-column label="状态" width="90" align="center"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag></template></el-table-column>
          <el-table-column prop="userCount" label="用户数" width="90" align="right" />
          <el-table-column prop="remark" label="备注" min-width="170" show-overflow-tooltip />
          <el-table-column label="创建时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.createTime) }}</template></el-table-column>
          <el-table-column label="操作" width="240" fixed="right" align="center">
            <template #default="{ row }"><el-button type="primary" link @click="openForm(row)">编辑</el-button><el-button type="primary" link @click="openPermissions(row)">权限</el-button><el-button type="danger" link @click="removeRole(row)">删除</el-button></template>
          </el-table-column>
        </el-table>
      </DataState>
    </el-card>
    <RoleFormDialog v-model="formVisible" :role="selectedRole" :loading="saving" @submit="saveRole" />
    <RolePermissionsDialog v-model="permissionVisible" :role="selectedRole" :permissions="permissions" :loading="saving" @submit="savePermissions" />
  </section>
</template>
