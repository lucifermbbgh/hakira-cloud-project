<script setup lang="ts">
import { computed } from 'vue'
import Decimal from 'decimal.js'

import MoneyText from '@/components/common/MoneyText.vue'
import type { TradePosition } from '@/api/trade'

const props = defineProps<{
  positions: TradePosition[]
  loading?: boolean
}>()
const positivePositions = computed(() => props.positions.filter((item) => {
  if (item.quantity === null) return false
  try { return new Decimal(item.quantity).gt(0) } catch { return false }
}))
const hasMarketValue = computed(() => positivePositions.value.some((item) => item.marketValue !== null))
const hasPnl = computed(() => positivePositions.value.some((item) => item.unrealizedPnl !== null))
</script>

<template>
  <el-table :data="positivePositions" v-loading="loading" stripe row-key="code" class="position-table">
    <el-table-column prop="code" label="标的代码" min-width="130" fixed="left" />
    <el-table-column prop="name" label="标的名称" min-width="130">
      <template #default="{ row }">{{ row.name || '--' }}</template>
    </el-table-column>
    <el-table-column label="持仓数量" min-width="130" align="right">
      <template #default="{ row }"><span class="quantity-text">{{ row.quantity ?? '--' }}</span></template>
    </el-table-column>
    <el-table-column label="T+1 可卖" min-width="130" align="right">
      <template #default="{ row }"><span class="quantity-text">{{ row.qtyAvailable ?? '--' }}</span></template>
    </el-table-column>
    <el-table-column label="持仓成本" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.costAmount" /></template>
    </el-table-column>
    <el-table-column v-if="hasMarketValue" label="市值" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.marketValue" /></template>
    </el-table-column>
    <el-table-column v-if="hasPnl" label="浮动盈亏" min-width="150" align="right">
      <template #default="{ row }"><MoneyText :value="row.unrealizedPnl" signed /></template>
    </el-table-column>
    <template #empty><el-empty description="当前没有持仓" :image-size="80" /></template>
  </el-table>
</template>
