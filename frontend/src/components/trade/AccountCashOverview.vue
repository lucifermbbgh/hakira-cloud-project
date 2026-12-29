<script setup lang="ts">
import type { TradeAccountOverview } from '@/api/trade'
import MoneyText from '@/components/common/MoneyText.vue'

defineProps<{ account: TradeAccountOverview }>()
</script>

<template>
  <el-card class="panel-card account-cash-overview" shadow="never" data-testid="account-cash-overview">
    <template #header><div class="panel-title">账户资金概览 <small>{{ account.accountId }}</small></div></template>
    <div class="account-cash-grid">
      <div class="account-cash-card account-cash-card--primary"><span>可用现金</span><strong><MoneyText :value="account.cashAvailable" /></strong><small>cashAvailable</small></div>
      <div class="account-cash-card"><span>总权益</span><strong><MoneyText :value="account.totalEquity" /></strong><small>totalEquity</small></div>
      <div class="account-cash-card"><span>持仓市值</span><strong><MoneyText :value="account.marketValue" /></strong><small>marketValue</small></div>
      <div class="account-cash-card"><span>浮动盈亏</span><strong><MoneyText :value="account.unrealizedPnl" signed /></strong><small>unrealizedPnl</small></div>
    </div>
    <div class="account-cash-secondary">
      <span>初始资金 <MoneyText :value="account.initialCash" /></span>
      <span>持仓成本 <MoneyText :value="account.positionCost" /></span>
      <span>持仓标的数 {{ account.positionCount }}</span>
    </div>
  </el-card>
</template>

<style scoped>
.account-cash-overview { margin-bottom: 18px; }
.account-cash-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; }
.account-cash-card { display: flex; flex-direction: column; gap: 5px; padding: 14px 16px; border: 1px solid var(--app-border); border-radius: 9px; background: #f7f9fd; }
.account-cash-card--primary { border-color: #a9c4ff; background: #eef4ff; }
.account-cash-card span { color: var(--app-muted); font-size: 12px; }
.account-cash-card strong { color: #16233c; font-size: 23px; font-variant-numeric: tabular-nums; }
.account-cash-card small { color: #8a95a7; font-size: 10px; }
.account-cash-secondary { display: flex; flex-wrap: wrap; gap: 10px 26px; margin-top: 14px; color: var(--app-muted); font-size: 12px; }
.account-cash-secondary .money-text { margin-left: 6px; color: #34425c; }
@media (max-width: 1000px) { .account-cash-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 560px) { .account-cash-grid { grid-template-columns: 1fr; } }
</style>
