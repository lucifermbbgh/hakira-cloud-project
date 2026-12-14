<script setup lang="ts">
import { ArrowDown, Fold, Expand, SwitchButton, User } from '@element-plus/icons-vue'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const app = useAppStore()
const auth = useAuthStore()
const title = computed(() => String(route.meta.title || '工作台'))

async function handleCommand(command: string): Promise<void> {
  if (command !== 'logout') return
  auth.logout()
  await router.replace({ name: 'Login' })
}
</script>

<template>
  <header class="app-header">
    <div class="app-header__left">
      <el-button text class="header-icon" aria-label="折叠侧边栏" @click="app.toggleSidebar">
        <el-icon :size="20"><Expand v-if="app.sidebarCollapsed" /><Fold v-else /></el-icon>
      </el-button>
      <div class="app-breadcrumb">
        <span>财务账簿</span>
        <span class="app-breadcrumb__separator">/</span>
        <strong>{{ title }}</strong>
      </div>
    </div>
    <div class="app-header__right">
      <span class="environment-badge"><i />开发环境</span>
      <el-dropdown trigger="click" @command="handleCommand">
        <button class="user-entry" type="button">
          <span class="user-avatar"><el-icon><User /></el-icon></span>
          <span>{{ auth.username || '用户' }}</span>
          <el-icon><ArrowDown /></el-icon>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="logout">
              <el-icon><SwitchButton /></el-icon>退出登录
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </div>
  </header>
</template>
