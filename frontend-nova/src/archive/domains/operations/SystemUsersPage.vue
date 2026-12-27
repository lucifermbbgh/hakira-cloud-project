<script setup lang="ts">
import { computed, onMounted } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import {
  ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage,
  ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId,
} from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/format'

import { getUsersArchive } from './api'
import type { SystemRoleArchive, SystemUserArchive } from './api'
import { enabledLabel } from './labels'

defineProps<ArchiveModuleProps>()

const state = useRequest(getUsersArchive)
const data = computed(() => state.data.value)
const users = computed(() => data.value?.users ?? [])
const roles = computed(() => data.value?.roles ?? [])
const activeUsers = computed(() => users.value.filter((user) => user.status === 1).length)
const assignedUsers = computed(() => users.value.filter((user) => user.roleIds.length > 0).length)
const roleErrors = computed(() => users.value.filter((user) => user.roleError).length)
const currentRoleNames = computed(() => {
  if (!data.value) return ''
  return data.value.currentRoles.map((code) => roles.value.find((role) => role.roleCode === code)?.roleName ?? code).join('、')
})

const columns: ArchiveRecordColumn<SystemUserArchive>[] = [
  { key: 'username', label: '用户名', width: '25%' },
  { key: 'roles', label: '已分配角色', width: '30%' },
  { key: 'status', label: '账号状态', align: 'center' },
  { key: 'registrationDate', label: '注册时间', value: (row) => formatDateTime(row.registrationDate) },
  { key: 'lastLoginDate', label: '最近登录', value: (row) => formatDateTime(row.lastLoginDate) },
]

function rolesFor(user: SystemUserArchive): SystemRoleArchive[] {
  return roles.value.filter((role) => user.roleIds.includes(role.id))
}

function roleCodes(user: SystemUserArchive): string {
  return rolesFor(user).map((role) => role.roleCode).join('、') || '--'
}

function load(): void {
  void state.execute()
}

onMounted(load)
</script>

<template>
  <div class="operations-module" data-testid="archive-domain-module" data-module-id="system-users">
    <ArchiveModulePage title="用户与角色" kicker="SYSTEM / USER DIRECTORY" description="按用户名阅读账号状态与真实角色关系；角色名称来自 RBAC 目录，用户标识仅作为辅助档案信息。">
      <template #actions><button class="archive-button archive-button--primary" type="button" :disabled="state.loading.value" @click="load">{{ state.loading.value ? '正在读取' : '刷新用户档案' }} ↻</button></template>
      <ArchiveDataState :loading="state.loading.value && !data" :error="state.error.value" :empty="Boolean(data) && users.length === 0" empty-text="当前没有系统用户" @retry="load">
        <div v-if="data" class="operations-stack">
          <p class="operations-notice">当前登录用户：<strong>{{ data.currentUsername || '--' }}</strong><template v-if="currentRoleNames"> · {{ currentRoleNames }}</template>。本页只读展示用户角色关系，单个角色关系读取失败时保留用户档案并标明原因。</p>
          <ArchiveMetricGrid :columns="3">
            <ArchiveMetric label="系统用户" code="USERS" :value="users.length" hint="来自 /user/getList 的真实用户清单" />
            <ArchiveMetric label="启用账号" code="ACTIVE" :value="activeUsers" :tone="activeUsers ? 'success' : 'neutral'" :hint="`${assignedUsers} 个账号已分配角色`" />
            <ArchiveMetric label="角色目录" code="ROLES" :value="roles.length" :tone="roleErrors ? 'warning' : 'neutral'" :hint="roleErrors ? `${roleErrors} 个用户的角色关系未能读取` : '用户角色关系读取完整'" />
          </ArchiveMetricGrid>

          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">USER & ROLE INDEX</span><h2>用户角色档案</h2><p>用户名为主索引，角色使用中文名称；可展开查看角色代码和次要技术标识。</p></div><small class="operations-count">{{ users.length }} 个用户</small></header>
            <div class="archive-panel__body">
              <ArchiveRecordTable :rows="users" :columns="columns" row-key="username" expandable>
                <template #cell-username="{ row }"><div class="operations-record-primary"><strong>{{ row.username || '未命名用户' }}</strong><span>{{ row.id === null ? '用户 ID 未由列表接口提供' : `用户档案 #${row.id}` }}</span></div></template>
                <template #cell-roles="{ row }">
                  <div v-if="rolesFor(row).length" class="operations-chip-list"><span v-for="role in rolesFor(row)" :key="role.id" class="operations-chip">{{ role.roleName || role.roleCode }}</span></div>
                  <span v-else-if="row.roleError" class="operations-inline-error">{{ row.roleError }}</span>
                  <span v-else class="operations-secondary">未分配角色</span>
                </template>
                <template #cell-status="{ row }"><ArchiveStatus :status="row.status === 1 ? 'ACTIVE' : 'DISABLED'" :label="enabledLabel(row.status)" /></template>
                <template #detail="{ row }"><ArchiveDetailGrid :columns="3" :items="[
                  { label: '用户名', value: row.username || '--' },
                  { label: '账号状态', value: enabledLabel(row.status) },
                  { label: '角色代码', value: roleCodes(row), mono: true },
                  { label: '注册时间', value: formatDateTime(row.registrationDate) },
                  { label: '最近登录', value: formatDateTime(row.lastLoginDate) },
                  { label: '角色读取状态', value: row.roleError || '读取成功' },
                ]" /><div v-if="row.id !== null" class="operations-technical-list"><ArchiveTechnicalId label="用户 ID" :value="String(row.id)" /></div></template>
              </ArchiveRecordTable>
            </div>
          </section>
        </div>
      </ArchiveDataState>
    </ArchiveModulePage>
  </div>
</template>
