<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getQuantMembers, getQuantMetricValues } from '@/api/quant'
import type { QuantIndustry, QuantMember, QuantMetric } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import { useRequest } from '@/composables/useRequest'
import { formatAmount } from '@/utils/formatAmount'
import { formatPercent } from '@/utils/formatPercent'
import { buildIndustryTree, metricNumber } from '@/utils/quantResearch'

const props = defineProps<{ industries: QuantIndustry[]; metrics: QuantMetric[] }>()
const tradeDate = ref('2026-12-22')
const selectedIndustry = ref('')
const selectedMember = ref('')
const membersState = useRequest(getQuantMembers)
const valuesState = useRequest(getQuantMetricValues)
const members = computed(() => membersState.data.value ?? [])
const treeData = computed(() => buildIndustryTree(props.industries))
async function selectIndustry(node: QuantIndustry): Promise<void> {
  selectedIndustry.value = node.industryCode
  selectedMember.value = ''
  valuesState.reset()
  await membersState.execute(node.industryCode)
}
async function selectMember(member: QuantMember): Promise<void> {
  selectedMember.value = member.code
  await valuesState.execute(tradeDate.value, member.code)
}
function metricName(code: string): string {
  return props.metrics.find((item) => item.metricCode === code)?.metricName || code
}
function metricValue(code: string, value: number | null): string {
  if (value === null) return '--'
  const metric = props.metrics.find((item) => item.metricCode === code)
  if (metric?.unit === 'ratio') return formatPercent(value, 4)
  if (metric?.unit === 'CNY') return formatAmount(value)
  return metricNumber(value, metric?.unit)
}
onMounted(async () => {
  const initial = props.industries.find((item) => item.industryCode === 'SW21-MED')
    ?? props.industries.find((item) => item.memberCount > 0)
    ?? props.industries[0]
  if (initial) await selectIndustry(initial)
})
</script>

<template>
  <section data-testid="quant-industry-page">
    <el-alert title="行业树仅用于当前研究样本筛选，不代表实时行业成分；接口尚未提供快照 as-of 与历史成分版本。" type="info" :closable="false" class="page-notice" />
    <div class="quant-catalog-grid">
      <el-card class="panel-card" shadow="never">
        <template #header><div class="panel-title">标的与行业 <small>{{ props.industries.length }} 个真实目录节点</small></div></template>
        <el-tree :data="treeData" node-key="industryCode" :props="{ label: 'industryName', children: 'children' }" default-expand-all highlight-current :current-node-key="selectedIndustry" @node-click="selectIndustry">
          <template #default="{ data: node }"><span>{{ node.industryName }} <small v-if="node.unassigned" class="text-muted">未归属</small> <small class="text-muted">{{ node.memberCount }}</small></span></template>
        </el-tree>
      </el-card>
      <el-card class="panel-card" shadow="never">
        <template #header><div class="panel-title">行业成员 <small>{{ members.length }} 只 · 点击查看当日指标</small></div></template>
        <DataState :loading="membersState.loading.value" :error="membersState.error.value" :empty="!members.length && !membersState.loading.value" empty-text="该行业暂无成员" @retry="selectedIndustry && membersState.execute(selectedIndustry)">
          <el-table :data="members" border stripe height="480" highlight-current-row @row-click="selectMember">
            <el-table-column prop="code" label="代码" width="110" />
            <el-table-column prop="name" label="名称" min-width="140" />
            <el-table-column prop="industryCode" label="行业代码" min-width="170" />
          </el-table>
        </DataState>
      </el-card>
    </div>
    <el-card class="panel-card reconcile-panel" shadow="never">
      <template #header><div class="panel-title">单股指标值 <small>{{ selectedMember || '请选择股票' }} · {{ tradeDate }}</small></div></template>
      <el-form inline @submit.prevent="selectedMember && valuesState.execute(tradeDate, selectedMember)">
        <el-form-item label="交易日"><el-date-picker v-model="tradeDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 155px" /></el-form-item>
        <el-form-item><el-button native-type="submit" type="primary" :disabled="!selectedMember">查询</el-button></el-form-item>
      </el-form>
      <DataState :loading="valuesState.loading.value" :error="valuesState.error.value" :empty="!selectedMember || valuesState.data.value?.length === 0" :empty-text="selectedMember ? '该股票当日暂无指标值' : '选择行业成员后查看真实指标值'" @retry="selectedMember && valuesState.execute(tradeDate, selectedMember)">
        <el-table :data="valuesState.data.value ?? []" border stripe max-height="400">
          <el-table-column label="指标" min-width="200"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.metricCode }}</strong><span>{{ metricName(row.metricCode) }}</span></div></template></el-table-column>
          <el-table-column label="值" min-width="160" align="right"><template #default="{ row }">{{ metricValue(row.metricCode, row.value) }}</template></el-table-column>
        </el-table>
      </DataState>
    </el-card>
  </section>
</template>
