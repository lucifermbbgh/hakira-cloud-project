<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDetailItem, ArchiveModuleProps, ArchiveRecordColumn } from '@/archive/contracts'
import { getQuantIndustries, getQuantMetrics, getQuantRules } from '@/api/quant'
import type { QuantRuleItem } from '@/api/quant'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveModulePage, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber } from '@/utils/format'
import { conditionText, logicText, ruleTypeText, tradeDateText } from './model'

defineProps<ArchiveModuleProps>()

const selectedRuleId = ref('')
const state = useRequest(async () => {
  const [rules, metrics, industries] = await Promise.all([getQuantRules(), getQuantMetrics(), getQuantIndustries()])
  return { rules, metrics, industries }
})

const rules = computed(() => state.data.value?.rules ?? [])
const selected = computed(() => rules.value.find((rule) => rule.ruleId === selectedRuleId.value))
const metricMap = computed(() => new Map((state.data.value?.metrics ?? []).map((metric) => [metric.metricCode, metric])))
const industryMap = computed(() => new Map((state.data.value?.industries ?? []).map((industry) => [industry.industryCode, industry])))
const activeCount = computed(() => rules.value.filter((rule) => rule.status === 'ACTIVE').length)
const selectedIndustryName = computed(() => selected.value ? industryMap.value.get(selected.value.industryCode)?.industryName || '未登记行业' : '--')
const selectedDetails = computed<ArchiveDetailItem[]>(() => {
  if (!selected.value) return []
  return [
    { label: '规则类型', value: ruleTypeText(selected.value.ruleType) },
    { label: '组合逻辑', value: logicText(selected.value.logicOp) },
    { label: '行业范围', value: selectedIndustryName.value },
    { label: '规则版本', value: `v${selected.value.version}` },
    { label: '入选数量上限', value: selected.value.topN === undefined ? '按触发结果保留' : `前 ${selected.value.topN} 名` },
    { label: '创建人', value: selected.value.createdBy || '未记录' },
    { label: '创建时间', value: formatDateTime(selected.value.createdAt) },
    { label: '最近更新', value: formatDateTime(selected.value.updatedAt) },
    { label: '规则 ID', value: selected.value.ruleId, copy: true },
  ]
})

const itemColumns: ArchiveRecordColumn<QuantRuleItem>[] = [
  { key: 'seq', label: '顺序', align: 'center', value: (row) => row.seq ?? '--' },
  { key: 'metricName', label: '指标名称', value: (row) => metricMap.value.get(row.metricCode)?.metricName || '未登记指标' },
  { key: 'condition', label: '触发条件与阈值', value: conditionText },
  { key: 'weight', label: '评分权重', align: 'right', value: (row) => row.weight === undefined ? '不参与评分' : `${formatNumber(row.weight, 4)} 分` },
  { key: 'role', label: '在规则中的作用', value: () => selected.value?.ruleType === 'SCORE' ? '横截面评分后加权汇总' : '按组合逻辑判断是否通过' },
  { key: 'metricCode', label: '指标代码' },
]

function selectRule(ruleId: string): void {
  selectedRuleId.value = ruleId
}

async function load(): Promise<void> {
  const result = await state.execute()
  if (!result) return
  selectedRuleId.value = result.rules.find((rule) => rule.ruleId === 'QR-MED-SCORE-V1')?.ruleId
    ?? result.rules[0]?.ruleId ?? ''
}

onMounted(() => { void load() })
</script>

<template>
  <ArchiveModulePage
    class="quant-archive"
    data-testid="archive-domain-module"
    data-module-id="quant-rules"
    title="量化规则蓝图档案"
    kicker="RULE BLUEPRINT / READ ONLY"
    description="以规则中文名、适用行业和版本阅读真实研究规则。逐项保留指标条件、阈值与评分权重，本页不提供规则写操作。"
  >
    <template #actions><span class="archive-eyebrow">CONDITIONS · WEIGHTS · VERSIONS</span><button class="archive-button" type="button" @click="load">重新读取</button></template>

    <ArchiveMetricGrid :columns="4">
      <ArchiveMetric label="规则档案" code="RULES" :value="state.data.value ? rules.length : '--'" hint="真实规则目录记录" />
      <ArchiveMetric label="生效规则" code="ACTIVE" :value="state.data.value ? activeCount : '--'" tone="success" hint="状态为生效中的规则" />
      <ArchiveMetric label="当前行业" code="UNIVERSE" :value="selectedIndustryName" :hint="selected?.industryCode || '尚未选择规则'" />
      <ArchiveMetric label="规则条目" code="CONDITIONS" :value="selected ? selected.items.length : '--'" :hint="selected ? `${ruleTypeText(selected.ruleType)} · v${selected.version}` : '选择规则后读取蓝图'" />
    </ArchiveMetricGrid>

    <ArchiveDataState :loading="state.loading.value && !state.data.value" :error="state.error.value" :empty="Boolean(state.data.value && rules.length === 0)" empty-text="当前没有量化规则档案" @retry="load">
      <div class="quant-archive__split">
        <section class="archive-panel" data-testid="rule-catalog">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">01 / HUMAN INDEX</span><h2>规则目录</h2><p>按中文名称与研究范围定位规则。</p></div><strong class="quant-archive__mono">{{ rules.length }} 条</strong></header>
          <div class="quant-archive__record-list">
            <button v-for="rule in rules" :key="rule.ruleId" type="button" class="quant-archive__record" :class="{ 'is-active': selectedRuleId === rule.ruleId }" data-testid="rule-record" @click="selectRule(rule.ruleId)">
              <span class="quant-archive__record-head"><time>{{ tradeDateText(rule.updatedAt) }}</time><ArchiveStatus :status="rule.status" /></span>
              <strong>{{ rule.ruleName || '未命名规则' }}</strong>
              <span class="quant-archive__record-meta"><span>{{ ruleTypeText(rule.ruleType) }}</span><span>{{ industryMap.get(rule.industryCode)?.industryName || '未登记行业' }}</span><span>v{{ rule.version }}</span></span>
              <p>{{ rule.description || '该规则未提供说明。' }}</p>
              <ArchiveTechnicalId label="规则 ID" :value="rule.ruleId" />
            </button>
          </div>
        </section>

        <section class="archive-panel" data-testid="rule-blueprint">
          <template v-if="selected">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / RULE SPECIFICATION</span><h2>规则定义与逐项参数</h2><p>{{ selectedIndustryName }} · 规则 v{{ selected.version }}</p></div><ArchiveStatus :status="selected.status" /></header>
            <div class="archive-panel__body quant-archive__section-stack">
              <div class="quant-archive__hero">
                <div><span class="archive-eyebrow">{{ ruleTypeText(selected.ruleType) }} / {{ selected.logicOp }}</span><h2>{{ selected.ruleName || '未命名规则' }}</h2><p>{{ selected.description || '该规则未提供说明。' }}</p></div>
                <div class="quant-archive__hero-side"><span class="archive-eyebrow">RULE VERSION</span><strong>v{{ selected.version }}</strong><span class="quant-archive__secondary">{{ selected.topN === undefined ? '保留全部触发结果' : `选取前 ${selected.topN} 名` }}</span></div>
              </div>
              <ArchiveDetailGrid :items="selectedDetails" :columns="3" />
              <div class="quant-archive__notice">研究流程：{{ selectedIndustryName }}股票池 → {{ logicText(selected.logicOp) }} → {{ selected.ruleType === 'SCORE' ? `按逐项权重形成评分并选取前 ${selected.topN ?? '--'} 名` : '形成触发证券集合' }}。</div>
              <section>
                <h3 class="quant-archive__section-title"><span>指标条件与评分权重</span><small>{{ selected.items.length }} 项真实参数</small></h3>
                <ArchiveRecordTable :rows="selected.items" :columns="itemColumns" row-key="metricCode" empty-text="该规则没有配置指标条目" data-testid="rule-items">
                  <template #cell-metricName="{ row }"><strong>{{ metricMap.get(row.metricCode)?.metricName || '未登记指标' }}</strong><span class="quant-archive__secondary">{{ metricMap.get(row.metricCode)?.description || '指标目录中没有说明' }}</span></template>
                  <template #cell-metricCode="{ row }"><ArchiveTechnicalId label="指标代码" :value="row.metricCode" /></template>
                </ArchiveRecordTable>
              </section>
            </div>
          </template>
          <ArchiveDataState v-else empty empty-text="从规则目录选择一条规则" />
        </section>
      </div>
    </ArchiveDataState>
  </ArchiveModulePage>
</template>
