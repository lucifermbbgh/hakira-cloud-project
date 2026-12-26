<script setup lang="ts">
import { useRouter } from 'vue-router'

import type { QuantDecision } from '@/api/quant'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatDateTime } from '@/utils/format'

defineProps<{ decisions: QuantDecision[] }>()
const router = useRouter()
</script>

<template>
  <div class="decision-queue" data-testid="decision-queue">
    <button v-for="decision in decisions" :key="decision.decisionId" class="decision-card" @click="router.push(`/quant/decisions/${decision.decisionId}`)">
      <span class="decision-card__top"><StatusTag :status="decision.status" /><span>{{ decision.decisionDate }}</span></span>
      <span class="decision-card__id entry-id">{{ decision.decisionId }}</span>
      <span class="decision-card__body"><span><small>规则 / 版本</small><strong>{{ decision.ruleId }} / v{{ decision.ruleVersion }}</strong></span><span><small>账户</small><strong>{{ decision.accountId }}</strong></span></span>
      <span class="decision-card__foot"><span>预算 <MoneyText :value="decision.totalBudget" /></span><span>{{ formatDateTime(decision.updatedAt) }} →</span></span>
    </button>
  </div>
</template>

<style scoped>
.decision-queue { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.decision-card { display: flex; flex-direction: column; min-width: 0; padding: 16px; color: var(--text-secondary); text-align: left; background: var(--surface-glass); border: 1px solid var(--border-subtle); border-radius: 8px; cursor: pointer; transition: border-color var(--duration-fast), transform var(--duration-fast); gap: 13px; }
.decision-card:hover { border-color: var(--border-strong); transform: translateY(-2px); }
.decision-card__top, .decision-card__foot, .decision-card__body { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.decision-card__top > span:last-child, .decision-card__foot { color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.decision-card__body > span { display: flex; flex-direction: column; min-width: 0; gap: 5px; }
.decision-card__body small { color: var(--text-muted); font-size: 9px; }
.decision-card__body strong { overflow: hidden; color: var(--text-secondary); font-size: 10px; font-weight: 500; text-overflow: ellipsis; white-space: nowrap; }
.decision-card__foot { padding-top: 11px; border-top: 1px solid var(--border-subtle); }
@media (max-width: 700px) { .decision-queue { grid-template-columns: 1fr; } }
</style>
