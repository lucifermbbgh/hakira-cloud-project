<script setup lang="ts">
import { computed } from 'vue'

import MoneyText from '@/components/common/MoneyText.vue'
import type { TradeAccount, TradePosition } from '@/api/trade'
import { sumAmounts } from '@/utils/formatAmount'

const props = defineProps<{
  account?: TradeAccount
  positions: TradePosition[]
}>()

const positionCost = computed(() => sumAmounts(props.positions.map((item) => item.costAmount)))
</script>

<template>
  <div class="metric-grid">
    <div class="metric-card">
      <div class="metric-card__label">可用现金</div>
      <div class="metric-card__value"><MoneyText :value="account?.cashAvailable" /></div>
      <div class="metric-card__hint">{{ account?.name || '模拟账户' }}</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">账户现金</div>
      <div class="metric-card__value"><MoneyText :value="account?.cashTotal" /></div>
      <div class="metric-card__hint">初始资金 <MoneyText :value="account?.initialCash" /></div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">持仓成本</div>
      <div class="metric-card__value"><MoneyText :value="positionCost" /></div>
      <div class="metric-card__hint">{{ positions.length }} 个持仓标的</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">账户总权益</div>
      <div class="metric-card__value text-muted">--</div>
      <div class="metric-card__hint">缺少市值及账户权益字段</div>
    </div>
  </div>
</template>
