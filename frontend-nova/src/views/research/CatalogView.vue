<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'

import { getLatestResearchDate, getQuantIndustries, getQuantMembers, getQuantMetrics, getQuantMetricValues } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import MetricCard from '@/components/common/MetricCard.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatNumber } from '@/utils/format'

const selectedIndustry = ref('')
const selectedCode = ref('')
const tradeDate = ref('')
const catalogState = useRequest(async () => {
  const [industries, metrics, latestDate] = await Promise.all([getQuantIndustries(), getQuantMetrics(), getLatestResearchDate()])
  return { industries, metrics, latestDate }
})
const memberState = useRequest(getQuantMembers)
const valueState = useRequest(getQuantMetricValues)
const metrics = computed(() => catalogState.data.value?.metrics ?? [])
const metricMap = computed(() => new Map(metrics.value.map((item) => [item.metricCode, item])))
const selectedMember = computed(() => (memberState.data.value ?? []).find((item) => item.code === selectedCode.value))
async function loadCatalog(): Promise<void> {
  const result = await catalogState.execute()
  if (!result) return
  tradeDate.value = result.latestDate
  selectedIndustry.value = result.industries.find((item) => item.industryCode === 'SW21-MED')?.industryCode ?? result.industries[0]?.industryCode ?? ''
  if (!selectedIndustry.value) await memberState.execute()
}
async function loadMembers(): Promise<void> {
  selectedCode.value = ''
  valueState.reset()
  const result = await memberState.execute(selectedIndustry.value || undefined)
  selectedCode.value = result?.[0]?.code ?? ''
  if (!selectedCode.value) valueState.reset()
}
function loadValues(): void {
  if (tradeDate.value && selectedCode.value) void valueState.execute(tradeDate.value, selectedCode.value)
  else valueState.reset()
}
watch(selectedIndustry, () => { if (catalogState.data.value) void loadMembers() })
watch([selectedCode, tradeDate], loadValues)
onMounted(loadCatalog)
</script>

<template>
  <div class="page-stack">
    <PageHeader kicker="RESEARCH / CATALOG" title="行业与指标目录" description="从真实行业股票池进入单股指标快照。指标日期取自已有研究运行，所有定义与数值均可追溯。">
      <span class="status-tag status-tag--success">REAL SNAPSHOT</span>
    </PageHeader>
    <DataState :loading="catalogState.loading.value && !catalogState.data.value" :error="catalogState.error.value" @retry="loadCatalog">
      <div class="industry-strip" data-testid="industry-list">
        <button v-for="industry in catalogState.data.value?.industries ?? []" :key="industry.industryCode" :class="{ 'is-active': selectedIndustry === industry.industryCode }" @click="selectedIndustry = industry.industryCode">
          <span class="industry-level">L{{ industry.level }}</span><strong>{{ industry.industryName }}</strong><span class="entry-id">{{ industry.industryCode }}</span><small>{{ industry.memberCount }} 只成分</small>
        </button>
      </div>

      <div class="split-layout catalog-layout">
        <NovaPanel index="01" title="行业成员" :subtitle="`${memberState.data.value?.length ?? 0} RECORDS`" flush>
          <DataState :loading="memberState.loading.value && !memberState.data.value" :error="memberState.error.value" :empty="!memberState.loading.value && !memberState.error.value && !memberState.data.value?.length" empty-text="该行业暂无成员" @retry="loadMembers">
            <el-table :data="memberState.data.value ?? []" highlight-current-row max-height="510" @row-click="(row: { code: string }) => selectedCode = row.code">
              <el-table-column prop="code" label="代码" width="110"><template #default="{ row }"><span class="entry-id">{{ row.code }}</span></template></el-table-column>
              <el-table-column prop="name" label="名称" min-width="140" />
              <el-table-column label="选中" width="70" align="center"><template #default="{ row }"><span :class="selectedCode === row.code ? 'text-success' : 'text-muted'">{{ selectedCode === row.code ? '●' : '○' }}</span></template></el-table-column>
            </el-table>
          </DataState>
        </NovaPanel>
        <NovaPanel index="02" title="单股指标快照" subtitle="9 METRICS / REAL VALUES">
          <template #extra>
            <el-date-picker v-model="tradeDate" type="date" value-format="YYYY-MM-DD" :clearable="false" style="width: 145px" data-testid="metric-date" />
          </template>
          <div class="snapshot-heading"><div><span class="kicker">SELECTED INSTRUMENT</span><h2>{{ selectedMember?.name || '未选择标的' }} <span>{{ selectedCode || '--' }}</span></h2></div><div><span>TRADE DATE</span><strong>{{ tradeDate || '--' }}</strong></div></div>
          <DataState :loading="valueState.loading.value" :error="valueState.error.value" :empty="!valueState.loading.value && !valueState.error.value && !valueState.data.value?.length" empty-text="该标的与交易日暂无指标值" @retry="loadValues">
            <div class="metric-grid metric-grid--compact value-grid" data-testid="metric-values">
              <MetricCard v-for="item in valueState.data.value ?? []" :key="item.metricCode" :label="metricMap.get(item.metricCode)?.metricName || item.metricCode" :code="item.metricCode" :value="item.value === null ? '--' : formatNumber(item.value, 6)" :hint="`${metricMap.get(item.metricCode)?.unit || '无单位'} · ${metricMap.get(item.metricCode)?.direction || '--'}`" />
            </div>
          </DataState>
        </NovaPanel>
      </div>

      <NovaPanel index="03" title="指标定义与版本" :subtitle="`${metrics.length} REGISTERED METRICS`" flush>
        <el-table :data="metrics" data-testid="metric-catalog">
          <el-table-column label="指标" min-width="180"><template #default="{ row }"><strong class="metric-name">{{ row.metricName }}</strong><div class="entry-id">{{ row.metricCode }}</div></template></el-table-column>
          <el-table-column prop="category" label="分类" width="105" />
          <el-table-column label="方向 / 单位" width="120"><template #default="{ row }">{{ row.direction }} / {{ row.unit || '--' }}</template></el-table-column>
          <el-table-column prop="windowDays" label="窗口" width="75" align="right" />
          <el-table-column prop="formula" label="公式" min-width="220"><template #default="{ row }"><span class="code-text">{{ row.formula }}</span></template></el-table-column>
          <el-table-column prop="description" label="说明" min-width="230" show-overflow-tooltip />
          <el-table-column label="版本 / 状态" width="120"><template #default="{ row }"><StatusTag :status="row.status" /><div class="version-text">v{{ row.version }}</div></template></el-table-column>
        </el-table>
      </NovaPanel>
    </DataState>
  </div>
</template>

<style scoped>
.industry-strip { display: grid; grid-template-columns: repeat(7, minmax(130px, 1fr)); gap: 10px; overflow-x: auto; padding-bottom: 4px; }
.industry-strip button { display: flex; align-items: flex-start; flex-direction: column; min-height: 126px; padding: 15px; color: var(--text-secondary); text-align: left; background: var(--surface-panel); border: 1px solid var(--border-subtle); border-radius: 8px; cursor: pointer; transition: all var(--duration-fast); gap: 7px; }
.industry-strip button:hover, .industry-strip button.is-active { border-color: var(--border-strong); background: linear-gradient(140deg, rgba(var(--accent-primary-rgb), .12), var(--surface-panel)); }
.industry-strip button.is-active { box-shadow: 0 0 20px rgba(var(--accent-primary-rgb), .07); }
.industry-level { color: var(--accent-primary); font-family: var(--font-mono); font-size: 9px; }
.industry-strip strong { color: var(--text-primary); font-size: 12px; font-weight: 500; }
.industry-strip small { margin-top: auto; color: var(--text-muted); font-size: 9px; }
.catalog-layout { grid-template-columns: minmax(290px, .62fr) minmax(0, 1.38fr); }
.snapshot-heading { display: flex; align-items: flex-end; justify-content: space-between; margin-bottom: 20px; padding-bottom: 18px; border-bottom: 1px solid var(--border-subtle); }
.snapshot-heading h2 { margin: 8px 0 0; font-size: 24px; font-weight: 400; }
.snapshot-heading h2 span { margin-left: 8px; color: var(--accent-primary); font-family: var(--font-mono); font-size: 15px; }
.snapshot-heading > div:last-child { display: flex; align-items: flex-end; flex-direction: column; gap: 6px; }
.snapshot-heading > div:last-child span { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
.snapshot-heading > div:last-child strong { color: var(--text-secondary); font-family: var(--font-mono); font-size: 12px; font-weight: 400; }
.value-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.value-grid :deep(.metric-card) { min-height: 125px; }
.value-grid :deep(.metric-value) { font-size: 22px; }
.metric-name { display: block; margin-bottom: 4px; color: var(--text-primary); font-weight: 500; }
.version-text { margin-top: 5px; color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
@media (max-width: 1250px) { .industry-strip { grid-template-columns: repeat(7, 145px); } .value-grid { grid-template-columns: repeat(2, 1fr); } }
</style>
