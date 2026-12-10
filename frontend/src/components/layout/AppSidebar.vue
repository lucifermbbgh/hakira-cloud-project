<script setup lang="ts">
import {
  DataAnalysis,
  Document,
  Files,
  Odometer,
  PieChart,
  Tickets,
  Warning,
} from '@element-plus/icons-vue'
import { computed } from 'vue'
import { useRoute } from 'vue-router'

import { useAppStore } from '@/stores/app'

const route = useRoute()
const app = useAppStore()
const activePath = computed(() => String(route.meta.menuPath || route.path))
</script>

<template>
  <aside class="app-sidebar" :class="{ 'is-collapsed': app.sidebarCollapsed }">
    <div class="app-brand">
      <div class="app-brand__mark">H</div>
      <div v-show="!app.sidebarCollapsed" class="app-brand__text">
        <strong>财务账簿</strong>
        <span>会计审计一体化</span>
      </div>
    </div>
    <el-menu
      :default-active="activePath"
      :collapse="app.sidebarCollapsed"
      :collapse-transition="false"
      router
      class="app-menu"
    >
      <el-menu-item index="/dashboard">
        <el-icon><Odometer /></el-icon>
        <template #title>交易驾驶舱</template>
      </el-menu-item>
      <el-sub-menu index="trade">
        <template #title>
          <el-icon><DataAnalysis /></el-icon>
          <span>交易管理</span>
        </template>
        <el-menu-item index="/trade/positions">
          <el-icon><PieChart /></el-icon>
          <template #title>持仓与成本</template>
        </el-menu-item>
        <el-menu-item index="/trade/fills">
          <el-icon><Tickets /></el-icon>
          <template #title>成交记录</template>
        </el-menu-item>
        <el-menu-item index="/trade/reconcile">
          <el-icon><Document /></el-icon>
          <template #title>每日对账</template>
        </el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="audit">
        <template #title>
          <el-icon><Warning /></el-icon>
          <span>审计中心</span>
        </template>
        <el-menu-item index="/audit/dashboard">审计看板</el-menu-item>
        <el-menu-item index="/audit/findings">异常命中</el-menu-item>
        <el-menu-item index="/audit/rules">规则目录</el-menu-item>
        <el-menu-item index="/audit/runs">跑批历史</el-menu-item>
        <el-menu-item index="/audit/logs">操作日志</el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="accounting">
        <template #title>
          <el-icon><Files /></el-icon>
          <span>会计核算</span>
        </template>
        <el-menu-item index="/accounting/vouchers">凭证工作台</el-menu-item>
        <el-menu-item index="/accounting/ledger">账簿中心</el-menu-item>
        <el-menu-item index="/accounting/reports">报表中心</el-menu-item>
        <el-menu-item index="/accounting/report-templates">报表模板</el-menu-item>
        <el-menu-item index="/accounting/reconciliation-runs">批处理对账</el-menu-item>
      </el-sub-menu>
    </el-menu>
    <div v-show="!app.sidebarCollapsed" class="app-sidebar__footer">网关环境 · 9000</div>
  </aside>
</template>
