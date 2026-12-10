<script setup lang="ts">
import { computed } from 'vue'

import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import type { TradeReconcile } from '@/api/trade'
import { amountsEqual } from '@/utils/formatAmount'

const props = defineProps<{ reconcile: TradeReconcile }>()
const rows = computed(() => [
  { label: '现金', trade: props.reconcile.cashAccount, ledger: props.reconcile.cashLedger, diff: props.reconcile.diffCash },
  { label: '持仓成本', trade: props.reconcile.positionCost, ledger: props.reconcile.costLedger, diff: props.reconcile.diffCost },
  { label: '已实现盈亏', trade: props.reconcile.realizedPnl, ledger: props.reconcile.pnlLedger, diff: props.reconcile.diffPnl },
])
</script>

<template>
  <div class="reconcile-list">
    <div v-for="row in rows" :key="row.label" class="reconcile-item">
      <div class="reconcile-item__heading">
        <strong>{{ row.label }}</strong>
        <StatusTag :status="amountsEqual(row.diff, 0) ? 'MATCHED' : 'UNMATCHED'" />
      </div>
      <dl>
        <div><dt>交易域</dt><dd><MoneyText :value="row.trade" /></dd></div>
        <div><dt>账簿</dt><dd><MoneyText :value="row.ledger" /></dd></div>
        <div><dt>差额</dt><dd><MoneyText :value="row.diff" signed /></dd></div>
      </dl>
    </div>
  </div>
</template>
