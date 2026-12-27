<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import {
  ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage,
  ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId,
} from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/format'

import { getRolesArchive } from './api'
import type { SystemPermissionArchive, SystemRoleArchive } from './api'
import { enabledLabel, permissionTypeLabel } from './labels'

defineProps<ArchiveModuleProps>()

const state = useRequest(getRolesArchive)
const activeView = ref<'roles' | 'permissions'>('roles')
const selectedRoleId = ref<number | null>(null)
const data = computed(() => state.data.value)
const roles = computed(() => data.value?.roles ?? [])
const permissions = computed(() => data.value?.permissions ?? [])
const enabledRoles = computed(() => roles.value.filter((role) => role.status === 1).length)
const enabledPermissions = computed(() => permissions.value.filter((permission) => permission.status === 1).length)
const assignments = computed(() => roles.value.reduce((total, role) => total + role.userCount, 0))
const selectedRole = computed(() => roles.value.find((role) => role.id === selectedRoleId.value))

const roleColumns: ArchiveRecordColumn<SystemRoleArchive>[] = [
  { key: 'roleName', label: '角色中文名', width: '24%' },
  { key: 'permissions', label: '已授权权限', width: '34%' },
  { key: 'status', label: '状态', align: 'center' },
  { key: 'userCount', label: '用户数', align: 'right' },
  { key: 'createTime', label: '创建时间', value: (row) => formatDateTime(row.createTime) },
  { key: 'action', label: '档案', align: 'center' },
]

const permissionColumns: ArchiveRecordColumn<SystemPermissionArchive>[] = [
  { key: 'permName', label: '权限中文名', width: '28%' },
  { key: 'permType', label: '权限类型' },
  { key: 'parent', label: '所属菜单' },
  { key: 'path', label: '菜单路径' },
  { key: 'sort', label: '顺序', align: 'right' },
  { key: 'status', label: '状态', align: 'center' },
]

function permissionsFor(role: SystemRoleArchive): SystemPermissionArchive[] {
  return permissions.value.filter((permission) => role.permissionIds.includes(permission.id))
}

function missingPermissionCount(role: SystemRoleArchive): number {
  return role.permissionIds.filter((id) => !permissions.value.some((permission) => permission.id === id)).length
}

function parentPermissionName(permission: SystemPermissionArchive): string {
  if (!permission.parentCode) return '一级目录'
  return permissions.value.find((item) => item.permCode === permission.parentCode)?.permName ?? permission.parentCode
}

function selectRole(role: SystemRoleArchive): void {
  selectedRoleId.value = role.id
}

function load(): void {
  void state.execute()
}

onMounted(load)
</script>

<template>
  <div class="operations-module" data-testid="archive-domain-module" data-module-id="system-roles">
    <ArchiveModulePage title="角色与权限" kicker="SYSTEM / ACCESS CATALOG" description="以角色中文名和权限中文名查阅真实授权关系，并保留角色代码、权限代码与菜单路径作为技术索引。">
      <template #actions><button class="archive-button archive-button--primary" type="button" :disabled="state.loading.value" @click="load">{{ state.loading.value ? '正在读取' : '刷新授权档案' }} ↻</button></template>
      <ArchiveDataState :loading="state.loading.value && !data" :error="state.error.value" :empty="Boolean(data) && roles.length === 0 && permissions.length === 0" empty-text="当前没有角色或权限记录" @retry="load">
        <div v-if="data" class="operations-stack">
          <ArchiveMetricGrid>
            <ArchiveMetric label="角色目录" code="ROLES" :value="roles.length" :hint="`${enabledRoles} 个角色启用`" />
            <ArchiveMetric label="用户角色关系" code="ASSIGNED" :value="assignments" hint="按各角色 userCount 汇总" />
            <ArchiveMetric label="权限目录" code="PERMISSIONS" :value="permissions.length" :hint="`${enabledPermissions} 项权限启用`" />
            <ArchiveMetric label="档案访问方式" code="READ ONLY" value="只读" tone="info" hint="角色与权限来自真实 RBAC 响应" />
          </ArchiveMetricGrid>

          <nav class="operations-tabs" aria-label="角色权限档案分类">
            <button type="button" :class="{ 'is-active': activeView === 'roles' }" @click="activeView = 'roles'">角色与授权 <span>{{ roles.length }}</span></button>
            <button type="button" :class="{ 'is-active': activeView === 'permissions' }" @click="activeView = 'permissions'">权限目录 <span>{{ permissions.length }}</span></button>
          </nav>

          <template v-if="activeView === 'roles'">
            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">ROLE GRANTS</span><h2>角色授权档案</h2><p>先看角色中文名与权限中文名，再进入单项档案查看角色说明。</p></div><small class="operations-count">{{ roles.length }} 个角色</small></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="roles.length === 0" empty-text="当前没有角色记录">
                  <ArchiveRecordTable :rows="roles" :columns="roleColumns" row-key="id" @row-click="selectRole">
                    <template #cell-roleName="{ row }"><button class="operations-primary-link" type="button" @click.stop="selectRole(row)"><strong>{{ row.roleName || row.roleCode || '未命名角色' }}</strong><span>{{ row.remark || '未填写角色说明' }}</span><small>{{ row.roleCode }}</small></button></template>
                    <template #cell-permissions="{ row }"><div v-if="permissionsFor(row).length" class="operations-chip-list"><span v-for="permission in permissionsFor(row).slice(0, 4)" :key="permission.id" class="operations-chip">{{ permission.permName || permission.permCode }}</span><span v-if="permissionsFor(row).length > 4" class="operations-secondary">另有 {{ permissionsFor(row).length - 4 }} 项，详见角色档案</span></div><span v-else class="operations-secondary">未分配权限</span></template>
                    <template #cell-status="{ row }"><ArchiveStatus :status="row.status === 1 ? 'ACTIVE' : 'DISABLED'" :label="enabledLabel(row.status)" /></template>
                    <template #cell-action="{ row }"><button class="archive-button operations-table-action" type="button" @click.stop="selectRole(row)">查看授权</button></template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section v-if="selectedRole" class="operations-detail" data-testid="role-permission-detail">
              <header class="operations-detail__header"><div><span class="archive-eyebrow">ROLE DOSSIER</span><h2>{{ selectedRole.roleName || selectedRole.roleCode }}</h2><p>{{ selectedRole.remark || '未填写角色说明' }}</p></div><button class="archive-button" type="button" @click="selectedRoleId = null">关闭详情</button></header>
              <ArchiveDetailGrid :columns="3" :items="[
                { label: '角色状态', value: enabledLabel(selectedRole.status) },
                { label: '用户数量', value: selectedRole.userCount },
                { label: '创建时间', value: formatDateTime(selectedRole.createTime) },
              ]" />
              <div class="operations-technical-list"><ArchiveTechnicalId label="角色 ID" :value="String(selectedRole.id)" /><ArchiveTechnicalId label="角色代码" :value="selectedRole.roleCode" /></div>
              <h3 class="operations-subheading">权限中文名 <span>{{ permissionsFor(selectedRole).length }} 项</span></h3>
              <ArchiveDataState :empty="permissionsFor(selectedRole).length === 0" empty-text="该角色未分配权限">
                <div class="operations-permission-grid"><article v-for="permission in permissionsFor(selectedRole)" :key="permission.id"><strong>{{ permission.permName || permission.permCode }}</strong><span>{{ permissionTypeLabel(permission.permType) }} · {{ parentPermissionName(permission) }}</span><small>{{ permission.permCode }}</small></article></div>
              </ArchiveDataState>
              <p v-if="missingPermissionCount(selectedRole)" class="operations-inline-error">{{ missingPermissionCount(selectedRole) }} 个权限 ID 未出现在当前权限目录中，未据此补造权限名称。</p>
            </section>
          </template>

          <section v-else class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">PERMISSION DIRECTORY</span><h2>权限中文目录</h2><p>菜单与操作权限按后端排序返回，权限代码置于名称下方。</p></div><small class="operations-count">{{ permissions.length }} 项权限</small></header>
            <div class="archive-panel__body">
              <ArchiveDataState :empty="permissions.length === 0" empty-text="当前没有权限记录">
                <ArchiveRecordTable :rows="permissions" :columns="permissionColumns" row-key="id">
                  <template #cell-permName="{ row }"><div class="operations-record-primary"><strong>{{ row.permName || row.permCode || '未命名权限' }}</strong><span>{{ row.permCode }}</span></div></template>
                  <template #cell-permType="{ row }">{{ permissionTypeLabel(row.permType) }}</template>
                  <template #cell-parent="{ row }">{{ parentPermissionName(row) }}</template>
                  <template #cell-path="{ row }"><span :class="{ 'operations-mono': row.path }">{{ row.path || '操作权限无菜单路径' }}</span></template>
                  <template #cell-status="{ row }"><ArchiveStatus :status="row.status === 1 ? 'ACTIVE' : 'DISABLED'" :label="enabledLabel(row.status)" /></template>
                </ArchiveRecordTable>
              </ArchiveDataState>
            </div>
          </section>
        </div>
      </ArchiveDataState>
    </ArchiveModulePage>
  </div>
</template>
