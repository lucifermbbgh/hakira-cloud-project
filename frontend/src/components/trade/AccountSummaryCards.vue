<script setup lang="ts">
import { computed } from 'vue'

import MoneyText from '@/components/common/MoneyText.vue'
import type { TradeAccount, TradeAccountOverview, TradePosition } from '@/api/trade'

const props = defineProps<{ account?: TradeAccount; overview?: TradeAccountOverview; positions: TradePosition[] }>()
const positionCount = computed(() => props.overview?.positionCount ?? props.positions.length)
</script>

<template>
  <div class="metric-grid">
    <div class="metric-card">
      <div class="metric-card__label">可用现金</div>
      <div class="metric-card__value"><MoneyText :value="overview?.cashAvailable ?? account?.cashAvailable" /></div>
      <div class="metric-card__hint">{{ account?.name || overview?.accountId || '模拟账户' }}</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">持仓市值</div>
      <div class="metric-card__value"><MoneyText :value="overview?.marketValue" /></div>
      <div class="metric-card__hint">{{ positionCount }} 个持仓标的</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">浮动盈亏</div>
      <div class="metric-card__value"><MoneyText :value="overview?.unrealizedPnl" signed /></div>
      <div class="metric-card__hint">按当前真实估值计算</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">账户总权益</div>
      <div class="metric-card__value"><MoneyText :value="overview?.totalEquity" /></div>
      <div class="metric-card__hint">现金 + 持仓市值</div>
    </div>
  </div>
</template>
