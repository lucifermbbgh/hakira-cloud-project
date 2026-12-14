<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { getCurrentIdentity, getRoles, getUserRoleIds, getUsers, setUserRoles } from '@/api/system'
import type { SystemUser } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import UserRolesDialog from '@/components/system/UserRolesDialog.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const requestState = useRequest(async () => {
  const [users, identity, roles] = await Promise.all([getUsers(), getCurrentIdentity(), getRoles()])
  await Promise.all(users.map(async (user) => {
    if (user.id === null && user.username === identity.username) user.id = identity.userId
    if (user.id !== null) user.roleIds = await getUserRoleIds(user.id)
  }))
  return { users, identity, roles }
})
const users = computed(() => requestState.data.value?.users ?? [])
const roles = computed(() => requestState.data.value?.roles ?? [])
const identity = computed(() => requestState.data.value?.identity)
const selectedUser = ref<SystemUser | null>(null)
const dialogVisible = ref(false)
const saving = ref(false)

function roleNames(user: SystemUser): string {
  return roles.value.filter((role) => user.roleIds.includes(role.id)).map((role) => role.roleName).join('、') || '--'
}
function openRoles(user: SystemUser): void {
  if (user.id === null) return
  selectedUser.value = user
  dialogVisible.value = true
}
async function handleSave(roleIds: number[]): Promise<void> {
  if (!selectedUser.value?.id) return
  saving.value = true
  try {
    await setUserRoles(selectedUser.value.id, roleIds)
    ElMessage.success('用户角色保存成功')
    dialogVisible.value = false
    await requestState.execute()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    saving.value = false
  }
}
onMounted(requestState.execute)
</script>

<template>
  <section>
    <PageHeader title="用户与角色" description="查看系统用户并分配角色；认证敏感字段不会进入页面" />
    <el-alert v-if="identity" :title="`当前用户 ${identity.username} · ${identity.roles.join('、') || '无角色'}`" type="info" :closable="false" class="page-notice" />
    <el-card class="panel-card" shadow="never">
      <DataState :loading="requestState.loading.value && !requestState.data.value" :error="requestState.error.value" :empty="!users.length && !requestState.loading.value && !requestState.error.value" empty-text="暂无用户" @retry="requestState.execute">
        <el-table :data="users" border stripe row-key="username">
          <el-table-column prop="username" label="用户名" min-width="160" />
          <el-table-column label="用户 ID" width="110" align="right"><template #default="{ row }">{{ row.id ?? '--' }}</template></el-table-column>
          <el-table-column label="状态" width="100" align="center"><template #default="{ row }"><el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag></template></el-table-column>
          <el-table-column label="角色" min-width="180"><template #default="{ row }">{{ roleNames(row) }}</template></el-table-column>
          <el-table-column label="注册时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.registrationDate) }}</template></el-table-column>
          <el-table-column label="最近登录" min-width="175"><template #default="{ row }">{{ formatDateTime(row.lastLoginDate) }}</template></el-table-column>
          <el-table-column label="操作" width="130" fixed="right" align="center">
            <template #default="{ row }"><el-button type="primary" link :disabled="row.id === null" @click="openRoles(row)">分配角色</el-button><div v-if="row.id === null" class="text-muted table-action-note">未提供用户 ID</div></template>
          </el-table-column>
        </el-table>
      </DataState>
    </el-card>
    <UserRolesDialog v-model="dialogVisible" :user="selectedUser" :roles="roles" :loading="saving" @submit="handleSave" />
  </section>
</template>
