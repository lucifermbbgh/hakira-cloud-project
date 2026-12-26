<script setup lang="ts">
import type { PortfolioSummary, RiskAlert } from '@/api/portfolio'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatDateTime, formatPercent } from '@/utils/format'

const props = defineProps<{ alerts: RiskAlert[]; portfolios: PortfolioSummary[] }>()
function portfolioName(id: string): string {
  return props.portfolios.find((item) => item.portfolioId === id)?.name || id || '--'
}
</script>

<template>
  <div class="risk-list" data-testid="risk-list">
    <article v-for="alert in alerts" :key="alert.alertId" class="risk-item">
      <div class="risk-item__rail"><StatusTag :status="alert.severity" /><span>{{ alert.ruleType }}</span></div>
      <div class="risk-item__content">
        <strong>{{ alert.message || '未提供风险说明' }}</strong>
        <div class="risk-item__meta"><span>{{ portfolioName(alert.portfolioId) }}</span><span>{{ alert.accountId || '--' }}</span><span>{{ alert.code ? `${alert.codeName || ''} ${alert.code}` : '组合级风险' }}</span></div>
        <div class="risk-item__foot"><span class="entry-id">{{ alert.alertId }}</span><span>{{ formatDateTime(alert.createdAt) }}</span></div>
      </div>
      <div class="risk-item__value"><span>实际 / 阈值</span><strong>{{ formatPercent(alert.metricValue) }}</strong><small>{{ formatPercent(alert.limitValue) }}</small></div>
    </article>
  </div>
</template>

<style scoped>
.risk-list { max-height: 510px; overflow: auto; }
.risk-item { display: grid; grid-template-columns: 92px minmax(0, 1fr) 100px; padding: 18px 20px; border-bottom: 1px solid var(--border-subtle); gap: 16px; }
.risk-item:last-child { border-bottom: 0; }
.risk-item__rail { display: flex; align-items: flex-start; flex-direction: column; gap: 8px; }
.risk-item__rail > span:last-child { color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; overflow-wrap: anywhere; }
.risk-item__content { min-width: 0; }
.risk-item__content > strong { display: block; color: var(--text-primary); font-size: 12px; font-weight: 500; line-height: 1.65; }
.risk-item__meta { display: flex; flex-wrap: wrap; margin-top: 8px; color: var(--text-secondary); font-size: 10px; gap: 12px; }
.risk-item__foot { display: flex; justify-content: space-between; margin-top: 9px; color: var(--text-muted); font-size: 9px; gap: 10px; }
.risk-item__value { display: flex; align-items: flex-end; flex-direction: column; }
.risk-item__value span { color: var(--text-muted); font-size: 8px; }
.risk-item__value strong { margin-top: 9px; color: var(--danger); font-family: var(--font-mono); font-size: 16px; font-weight: 500; }
.risk-item__value small { margin-top: 4px; color: var(--text-muted); font-family: var(--font-mono); }
@media (max-width: 700px) { .risk-item { grid-template-columns: 74px minmax(0, 1fr); } .risk-item__value { display: none; } }
</style>
