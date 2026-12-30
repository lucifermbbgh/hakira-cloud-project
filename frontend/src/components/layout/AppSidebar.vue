<script setup lang="ts">
import {
  DataAnalysis,
  Files,
  Monitor,
  Odometer,
  Setting,
  TrendCharts,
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
      unique-opened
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
        <el-menu-item index="/trade/positions">持仓与估值</el-menu-item>
        <el-menu-item index="/trade/fills">成交记录</el-menu-item>
        <el-menu-item index="/trade/orders">委托与执行</el-menu-item>
        <el-menu-item index="/trade/market">行情研究</el-menu-item>
        <el-menu-item index="/trade/strategies">策略运行</el-menu-item>
        <el-menu-item index="/trade/portfolios">组合与风控</el-menu-item>
        <el-menu-item index="/trade/operations">交易运营</el-menu-item>
        <el-menu-item index="/trade/reconcile">每日对账</el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="realtime">
        <template #title>
          <el-icon><Monitor /></el-icon>
          <span>实时运营</span>
        </template>
        <el-menu-item index="/realtime/bigdata">数据底座</el-menu-item>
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
        <el-menu-item index="/audit/chain">链上存证</el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="accounting">
        <template #title>
          <el-icon><Files /></el-icon>
          <span>会计核算</span>
        </template>
        <el-menu-item index="/accounting/vouchers">凭证工作台</el-menu-item>
        <el-menu-item index="/accounting/ledger">账簿中心</el-menu-item>
        <el-menu-item index="/accounting/reports">报表中心</el-menu-item>
        <el-menu-item index="/accounting/report-delivery">模板与导出</el-menu-item>
        <el-menu-item index="/accounting/budget">预算执行</el-menu-item>
        <el-menu-item index="/accounting/reconciliation-runs">批处理对账</el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="quant">
        <template #title>
          <el-icon><TrendCharts /></el-icon>
          <span>量化研究</span>
        </template>
        <el-menu-item index="/quant/research/catalog">标的与行业</el-menu-item>
        <el-menu-item index="/quant/research/metrics">指标库</el-menu-item>
        <el-menu-item index="/quant/research/rules">规则库</el-menu-item>
        <el-menu-item index="/quant/research/hits">规则命中审查</el-menu-item>
        <el-menu-item index="/quant/research/runs">运行结果看板</el-menu-item>
        <el-menu-item index="/quant/research/decisions">决策与复盘</el-menu-item>
        <el-menu-item index="/quant/research/in-flight">持仓处置</el-menu-item>
        <el-menu-item index="/quant/research/post-trade">阶段交易评价</el-menu-item>
      </el-sub-menu>
      <el-sub-menu index="system">
        <template #title>
          <el-icon><Setting /></el-icon>
          <span>系统管理</span>
        </template>
        <el-menu-item index="/system/users">用户与角色</el-menu-item>
        <el-menu-item index="/system/roles">角色与权限</el-menu-item>
        <el-menu-item index="/system/dictionaries">基础字典</el-menu-item>
      </el-sub-menu>
    </el-menu>
    <div v-show="!app.sidebarCollapsed" class="app-sidebar__footer">网关环境 · 9000</div>
  </aside>
</template>
