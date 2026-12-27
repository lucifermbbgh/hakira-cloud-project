<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getLatestResearchDate, getQuantIndustries, getQuantMembers, getQuantMetrics, getQuantMetricValues } from '@/api/quant'
import type { QuantIndustry, QuantMember, QuantMetric, QuantMetricValue } from '@/api/quant'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatNumber } from '@/utils/format'
import { directionText, tradeDateText, unitText } from './model'

defineProps<ArchiveModuleProps>()

const selectedIndustryCode = ref('')
const selectedCode = ref('')
const tradeDate = ref('')
const catalogState = useRequest(async () => {
  const [industries, metrics, latestDate] = await Promise.all([
    getQuantIndustries(), getQuantMetrics(), getLatestResearchDate(),
  ])
  return { industries, metrics, latestDate }
})
const memberState = useRequest(getQuantMembers)
const valueState = useRequest(getQuantMetricValues)
let memberSequence = 0

const industries = computed(() => catalogState.data.value?.industries ?? [])
const metrics = computed(() => catalogState.data.value?.metrics ?? [])
const members = computed(() => memberState.data.value ?? [])
const metricMap = computed(() => new Map(metrics.value.map((metric) => [metric.metricCode, metric])))
const industryMap = computed(() => new Map(industries.value.map((industry) => [industry.industryCode, industry])))
const selectedIndustry = computed(() => industryMap.value.get(selectedIndustryCode.value))
const selectedMember = computed(() => members.value.find((member) => member.code === selectedCode.value))
const valueRows = computed(() => (valueState.data.value ?? []).map((value) => ({
  ...value,
  metric: metricMap.value.get(value.metricCode),
})))

const industryColumns: ArchiveRecordColumn<QuantIndustry>[] = [
  { key: 'industryName', label: '行业名称' },
  { key: 'standardCode', label: '分类标准', value: (row) => row.standardCode || '--' },
  { key: 'level', label: '层级', align: 'center', value: (row) => `L${row.level}` },
  { key: 'parentCode', label: '上级行业', value: (row) => row.parentCode ? industryMap.value.get(row.parentCode)?.industryName || row.parentCode : '无上级行业' },
  { key: 'memberCount', label: '成分数量', align: 'right', value: (row) => `${formatNumber(row.memberCount, 0)} 只` },
  { key: 'industryCode', label: '行业代码' },
]

const memberColumns: ArchiveRecordColumn<QuantMember>[] = [
  { key: 'name', label: '标的名称' },
  { key: 'code', label: '证券代码' },
  { key: 'industryCode', label: '所属行业', value: (row) => industryMap.value.get(row.industryCode)?.industryName || selectedIndustry.value?.industryName || row.industryCode },
]

const metricColumns: ArchiveRecordColumn<QuantMetric>[] = [
  { key: 'metricName', label: '指标名称' },
  { key: 'category', label: '分类' },
  { key: 'direction', label: '评分方向', value: (row) => directionText(row.direction) },
  { key: 'unit', label: '单位', value: (row) => unitText(row.unit) },
  { key: 'windowDays', label: '观察窗口', align: 'right', value: (row) => `${row.windowDays} 个交易日` },
  { key: 'formula', label: '计算公式' },
  { key: 'description', label: '指标说明', value: (row) => row.description || '未提供说明' },
  { key: 'version', label: '版本', value: (row) => `v${row.version || '--'}` },
  { key: 'status', label: '状态' },
]

const valueColumns: ArchiveRecordColumn<QuantMetricValue & { metric?: QuantMetric }>[] = [
  { key: 'metricName', label: '指标名称', value: (row) => row.metric?.metricName || '未登记指标' },
  { key: 'value', label: '真实值', align: 'right', value: (row) => row.value === null ? '--' : formatNumber(row.value, 6) },
  { key: 'unit', label: '单位', value: (row) => unitText(row.metric?.unit) },
  { key: 'direction', label: '评分方向', value: (row) => directionText(row.metric?.direction) },
  { key: 'windowDays', label: '观察窗口', value: (row) => row.metric ? `${row.metric.windowDays} 个交易日` : '--' },
  { key: 'metricCode', label: '指标代码' },
]

async function loadValues(): Promise<void> {
  const code = selectedCode.value
  const date = tradeDate.value
  valueState.reset()
  if (!code || !date) return
  await valueState.execute(date, code)
}

async function selectMember(code: string): Promise<void> {
  selectedCode.value = code
  await loadValues()
}

async function loadMembers(): Promise<void> {
  const industryCode = selectedIndustryCode.value
  const current = ++memberSequence
  selectedCode.value = ''
  memberState.reset()
  valueState.reset()
  if (!industryCode) return
  const result = await memberState.execute(industryCode)
  if (current !== memberSequence || selectedIndustryCode.value !== industryCode) return
  selectedCode.value = result?.[0]?.code ?? ''
  if (selectedCode.value) await loadValues()
}

async function selectIndustry(industryCode: string): Promise<void> {
  selectedIndustryCode.value = industryCode
  await loadMembers()
}

async function load(): Promise<void> {
  memberSequence += 1
  memberState.reset()
  valueState.reset()
  selectedCode.value = ''
  const result = await catalogState.execute()
  if (!result) return
  tradeDate.value = result.latestDate
  selectedIndustryCode.value = result.industries.find((item) => item.industryCode === 'SW21-MED')?.industryCode
    ?? result.industries[0]?.industryCode ?? ''
  await loadMembers()
}

onMounted(() => { void load() })
</script>

<template>
  <ArchiveModulePage
    class="quant-archive"
    data-testid="archive-domain-module"
    data-module-id="quant-catalog"
    title="行业与指标研究档案"
    kicker="RESEARCH CATALOG / REAL SNAPSHOT"
    description="查阅真实行业分类、成分证券和指标定义，并按研究交易日读取单股指标值。行业代码与指标代码仅作技术索引。"
  >
    <template #actions>
      <span class="archive-eyebrow">READ ONLY / GET ONLY</span>
      <button class="archive-button" type="button" @click="load">重新读取</button>
    </template>

    <ArchiveMetricGrid :columns="4">
      <ArchiveMetric label="行业目录" code="INDUSTRIES" :value="catalogState.data.value ? industries.length : '--'" hint="当前接口返回的行业记录" />
      <ArchiveMetric label="指标定义" code="METRICS" :value="catalogState.data.value ? metrics.length : '--'" hint="含公式、方向、窗口与版本" />
      <ArchiveMetric label="当前行业" code="UNIVERSE" :value="selectedIndustry?.industryName || '--'" :hint="selectedIndustry ? `${selectedIndustry.memberCount} 只成分证券` : '尚未选择行业'" />
      <ArchiveMetric label="研究交易日" code="TRADE DATE" :value="tradeDateText(tradeDate)" hint="取自已有的最新研究运行日期" />
    </ArchiveMetricGrid>

    <ArchiveDataState
      :loading="catalogState.loading.value && !catalogState.data.value"
      :error="catalogState.error.value"
      :empty="Boolean(catalogState.data.value && industries.length === 0 && metrics.length === 0)"
      empty-text="当前没有行业与指标档案"
      @retry="load"
    >
      <section class="archive-panel" data-testid="industry-catalog">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">01 / INDUSTRY REGISTER</span><h2>行业分类与成分规模</h2><p>选择行业后读取该行业的真实成员。</p></div><strong class="quant-archive__mono">{{ industries.length }} 条记录</strong></header>
        <div class="archive-panel__body">
          <ArchiveRecordTable :rows="industries" :columns="industryColumns" row-key="industryCode" empty-text="暂无行业分类" @row-click="selectIndustry($event.industryCode)">
            <template #cell-industryName="{ row }">
              <button type="button" class="quant-archive__table-link" :class="{ 'is-active': selectedIndustryCode === row.industryCode }" data-testid="industry-record" @click.stop="selectIndustry(row.industryCode)"><strong>{{ row.industryName || '未命名行业' }}</strong><span class="quant-archive__secondary">点击查看行业成员</span></button>
            </template>
            <template #cell-industryCode="{ row }"><ArchiveTechnicalId label="行业代码" :value="row.industryCode" /></template>
          </ArchiveRecordTable>
        </div>
      </section>

      <div class="quant-archive__split quant-archive__split--balanced">
        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / INDUSTRY MEMBERS</span><h2>{{ selectedIndustry?.industryName || '行业成员' }}</h2><p>点击标的读取指标快照。</p></div><strong class="quant-archive__mono">{{ members.length }} 只</strong></header>
          <div class="archive-panel__body">
            <ArchiveDataState :loading="memberState.loading.value" :error="memberState.error.value" :empty="!memberState.loading.value && !memberState.error.value && members.length === 0" :empty-text="selectedIndustryCode ? '该行业暂无成员' : '请先选择行业'" @retry="loadMembers">
              <ArchiveRecordTable :rows="members" :columns="memberColumns" row-key="code" data-testid="industry-members" @row-click="selectMember($event.code)">
                <template #cell-name="{ row }"><button type="button" class="quant-archive__table-link" :class="{ 'is-active': selectedCode === row.code }" @click.stop="selectMember(row.code)"><strong>{{ row.name || '未命名标的' }}</strong><span class="quant-archive__secondary">{{ selectedCode === row.code ? '当前指标快照标的' : '点击查看指标值' }}</span></button></template>
                <template #cell-code="{ row }"><span class="quant-archive__mono">{{ row.code }}</span></template>
              </ArchiveRecordTable>
            </ArchiveDataState>
          </div>
        </section>

        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">03 / METRIC SNAPSHOT</span><h2>{{ selectedMember?.name || '单股指标快照' }}</h2><p>{{ selectedMember ? `${selectedMember.code} · ${tradeDateText(tradeDate)}` : '选择行业成员后读取真实指标值' }}</p></div></header>
          <div class="archive-panel__body quant-archive__section-stack">
            <form class="quant-archive__toolbar" @submit.prevent="loadValues">
              <label><span>研究交易日</span><input v-model="tradeDate" type="date" data-testid="metric-date" /></label>
              <button class="archive-button archive-button--primary" type="submit" :disabled="!selectedCode || !tradeDate || valueState.loading.value">读取指标值</button>
              <span class="quant-archive__toolbar-note">单日单标的查询<br />不生成研究数据</span>
            </form>
            <ArchiveDataState :loading="valueState.loading.value" :error="valueState.error.value" :empty="!valueState.loading.value && !valueState.error.value && valueRows.length === 0" :empty-text="selectedCode && tradeDate ? '该标的与交易日暂无指标值' : '请选择标的并填写交易日'" @retry="loadValues">
              <ArchiveRecordTable :rows="valueRows" :columns="valueColumns" row-key="metricCode" data-testid="metric-values" />
            </ArchiveDataState>
            <ArchiveDetailGrid v-if="selectedMember" :items="[{ label: '标的名称', value: selectedMember.name }, { label: '证券代码', value: selectedMember.code, mono: true }, { label: '所属行业', value: selectedIndustry?.industryName }, { label: '交易日', value: tradeDateText(tradeDate) }]" />
          </div>
        </section>
      </div>

      <section class="archive-panel" data-testid="metric-catalog">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">04 / METRIC DEFINITIONS</span><h2>指标定义、公式与版本</h2><p>所有评分名称均使用真实指标中文名，代码作为辅助索引。</p></div><strong class="quant-archive__mono">{{ metrics.length }} 项指标</strong></header>
        <div class="archive-panel__body">
          <ArchiveRecordTable :rows="metrics" :columns="metricColumns" row-key="metricCode" empty-text="暂无指标定义">
            <template #cell-metricName="{ row }"><strong>{{ row.metricName || '未命名指标' }}</strong><span class="quant-archive__secondary quant-archive__mono">{{ row.metricCode }}</span></template>
            <template #cell-formula="{ row }"><code class="quant-archive__formula">{{ row.formula || '--' }}</code></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" /></template>
          </ArchiveRecordTable>
        </div>
      </section>
    </ArchiveDataState>
  </ArchiveModulePage>
</template>
