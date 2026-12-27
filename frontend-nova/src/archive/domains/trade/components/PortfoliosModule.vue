<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getErrorMessage } from '@/api/result'
import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getPortfolios, getRiskAlerts } from '@/archive/domains/trade/api'
import { date, dateTime, formatNumber, instrumentName, ruleLabel, statusLabel } from '@/archive/domains/trade/format'
import type { PortfolioSummary, RiskAlert } from '@/archive/domains/trade/model'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import TradeModuleFrame from '@/archive/domains/trade/components/TradeModuleFrame.vue'
import TradeSection from '@/archive/domains/trade/components/TradeSection.vue'

defineProps<ArchiveModuleProps>()
const portfolios = ref<PortfolioSummary[]>([])
const alerts = ref<RiskAlert[]>([])
const portfolioId = ref('')
const status = ref('')
const loading = ref(false)
const alertsLoading = ref(false)
const error = ref('')
const alertError = ref('')
let sequence = 0

const activeCount = computed(() => portfolios.value.filter((item) => item.status === 'ACTIVE').length)
const openCount = computed(() => alerts.value.filter((item) => item.status === 'OPEN').length)
const itemCount = computed(() => portfolios.value.reduce((sum, item) => sum + item.itemCount, 0))

const alertColumns: ArchiveRecordColumn<RiskAlert>[] = [
  { key: 'rule', label: '规则名称 / 标的', width: '32%' },
  { key: 'message', label: '风险说明', width: '30%' },
  { key: 'metric', label: '实际值 / 限额', align: 'right', value: (row) => `${formatNumber(row.metricValue, 4)} / ${formatNumber(row.limitValue, 4)}` },
  { key: 'tradeDate', label: '交易日期', value: (row) => date(row.tradeDate) },
  { key: 'severity', label: '严重度' },
  { key: 'status', label: '处理状态' },
]

async function loadAlerts(): Promise<RiskAlert[]> {
  return getRiskAlerts({ portfolioId: portfolioId.value || undefined, status: status.value || undefined, limit: 100 })
}

async function applyFilters(): Promise<void> {
  const requestId = ++sequence
  alertsLoading.value = true
  alertError.value = ''
  try {
    const items = await loadAlerts()
    if (requestId === sequence) alerts.value = items
  } catch (reason) {
    if (requestId === sequence) alertError.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) alertsLoading.value = false
  }
}

async function load(): Promise<void> {
  const requestId = ++sequence
  loading.value = true
  error.value = ''
  alertError.value = ''
  try {
    const [portfolioItems, alertItems] = await Promise.all([
      getPortfolios(), getRiskAlerts({ portfolioId: portfolioId.value || undefined, status: status.value || undefined, limit: 100 }),
    ])
    if (requestId !== sequence) return
    portfolios.value = portfolioItems
    alerts.value = alertItems
  } catch (reason) {
    if (requestId === sequence) error.value = getErrorMessage(reason)
  } finally {
    if (requestId === sequence) loading.value = false
  }
}

onMounted(() => { void load() })
</script>

<template>
  <TradeModuleFrame :module-id="entry.id" title="组合与风险档案" :kicker="`${entry.english} / PORTFOLIO REGISTER`" description="以组合名称、账户名称和风控规则阅读真实档案；告警查询使用服务端限量语义，不提供确认或调仓写操作。">
    <ArchiveDataState :loading="loading" :error="error" @retry="load">
      <ArchiveMetricGrid>
        <ArchiveMetric label="组合档案" :value="formatNumber(portfolios.length, 0)" :hint="`${activeCount} 个生效组合`" code="PORTFOLIOS" />
        <ArchiveMetric label="组合成分合计" :value="formatNumber(itemCount, 0)" hint="按各组合真实成分数汇总" code="CONSTITUENTS" />
        <ArchiveMetric label="当前结果待处理" :value="formatNumber(openCount, 0)" :tone="openCount ? 'danger' : 'success'" hint="按当前筛选结果统计" code="OPEN ALERTS" />
        <ArchiveMetric label="本次告警记录" :value="formatNumber(alerts.length, 0)" hint="服务端 limit = 100" code="LIMITED RESULT" />
      </ArchiveMetricGrid>

      <TradeSection title="投资组合" eyebrow="HUMAN-READABLE PORTFOLIOS" :meta="`${portfolios.length} 个真实组合`">
        <ArchiveDataState :empty="!portfolios.length" empty-text="尚未建立投资组合">
          <div class="portfolio-grid">
            <article v-for="portfolio in portfolios" :key="portfolio.portfolioId" class="portfolio-card">
              <header><span class="archive-eyebrow">{{ portfolio.accountName || '交易账户' }}</span><ArchiveStatus :status="portfolio.status" /></header>
              <h2>{{ portfolio.name || '未命名组合' }}</h2>
              <p>{{ portfolio.description || '该组合未提供补充说明' }}</p>
              <dl><div><dt>成分标的</dt><dd>{{ portfolio.itemCount }} 个</dd></div><div><dt>所属账户</dt><dd>{{ portfolio.accountName || portfolio.accountId }}</dd></div></dl>
              <footer><ArchiveTechnicalId label="组合技术标识" :value="portfolio.portfolioId" /></footer>
            </article>
          </div>
        </ArchiveDataState>
      </TradeSection>

      <TradeSection title="风控规则告警" eyebrow="RISK RULE EVIDENCE" meta="按组合和处理状态进行真实限量查询">
        <form class="risk-filters" @submit.prevent="applyFilters">
          <label>投资组合<select v-model="portfolioId"><option value="">全部组合</option><option v-for="portfolio in portfolios" :key="portfolio.portfolioId" :value="portfolio.portfolioId">{{ portfolio.name }} · {{ portfolio.accountName }}</option></select></label>
          <label>处理状态<select v-model="status"><option value="">全部状态</option><option value="OPEN">待处理</option><option value="ACKED">已确认</option></select></label>
          <button type="submit" :disabled="alertsLoading">{{ alertsLoading ? '查询中…' : '查询告警' }}</button>
        </form>
        <ArchiveDataState :loading="alertsLoading" :error="alertError" :empty="!alerts.length" empty-text="当前筛选条件下没有风控告警" @retry="applyFilters">
          <ArchiveRecordTable :rows="alerts" :columns="alertColumns" row-key="alertId" expandable>
            <template #cell-rule="{ row }"><div class="risk-rule"><strong>{{ ruleLabel(row.ruleType) }}</strong><span>{{ instrumentName(row.codeName, row.code) }}</span><ArchiveTechnicalId label="告警技术标识" :value="row.alertId" /></div></template>
            <template #cell-severity="{ row }"><ArchiveStatus :status="row.severity" /></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="statusLabel(row.status)" /></template>
            <template #detail="{ row }"><div class="risk-detail"><p>{{ row.message || '该告警未提供补充说明' }}</p><dl><div><dt>规则</dt><dd>{{ ruleLabel(row.ruleType) }}</dd></div><div><dt>记录时间</dt><dd>{{ dateTime(row.createdAt) }}</dd></div><div><dt>确认时间</dt><dd>{{ dateTime(row.ackedAt) }}</dd></div><div><dt>确认人</dt><dd>{{ row.ackedBy || '--' }}</dd></div><div><dt>告警状态</dt><dd>{{ statusLabel(row.status) }}</dd></div><div><dt>账户技术标识</dt><dd><ArchiveTechnicalId label="账户" :value="row.accountId" /></dd></div></dl></div></template>
          </ArchiveRecordTable>
        </ArchiveDataState>
      </TradeSection>
    </ArchiveDataState>
  </TradeModuleFrame>
</template>

<style scoped>
.portfolio-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.portfolio-card { display: flex; min-width: 0; min-height: 255px; flex-direction: column; padding: 20px; border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); }
.portfolio-card header { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.portfolio-card h2 { margin: 18px 0 10px; font-size: 21px; font-weight: 400; letter-spacing: -.03em; overflow-wrap: anywhere; }
.portfolio-card > p { margin: 0 0 18px; color: var(--archive-muted); font-size: 10px; line-height: 1.7; }
.portfolio-card dl { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: auto 0 17px; border-top: 1px solid var(--archive-line); }
.portfolio-card dl > div { padding: 12px 8px 0 0; }
.portfolio-card dt { color: var(--archive-muted); font-size: 8px; }
.portfolio-card dd { margin: 5px 0 0; font-size: 10px; overflow-wrap: anywhere; }
.portfolio-card footer { padding-top: 12px; border-top: 1px solid var(--archive-line); }
.risk-filters { display: grid; grid-template-columns: minmax(240px, 1fr) minmax(160px, .5fr) auto; align-items: end; margin-bottom: 18px; gap: 12px; }
.risk-filters label { display: flex; flex-direction: column; color: var(--archive-muted); font-size: 9px; gap: 7px; }
.risk-filters select { height: 38px; padding: 0 10px; color: var(--archive-ink); background: var(--archive-paper-deep); border: 1px solid var(--archive-line); border-radius: 0; font-size: 11px; }
.risk-filters button { height: 38px; padding: 0 18px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; }
.risk-rule { display: flex; align-items: flex-start; flex-direction: column; gap: 7px; }
.risk-rule strong { font-size: 12px; font-weight: 500; }
.risk-rule > span { color: var(--archive-muted); font-size: 10px; }
.risk-detail > p { margin: 0 0 14px; color: var(--archive-ink); font-size: 11px; line-height: 1.7; }
.risk-detail dl { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); margin: 0; gap: 12px; }
.risk-detail dt { color: var(--archive-muted); font-size: 8px; }
.risk-detail dd { margin: 5px 0 0; font-size: 10px; }
@media (max-width: 1100px) { .portfolio-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 680px) { .portfolio-grid, .risk-filters, .risk-detail dl { grid-template-columns: 1fr; } }
</style>
