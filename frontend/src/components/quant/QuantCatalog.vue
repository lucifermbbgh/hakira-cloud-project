<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getQuantIndustries, getQuantMembers, getQuantMetrics, getQuantMetricValues } from '@/api/quant'
import type { QuantIndustry, QuantMember } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import { useRequest } from '@/composables/useRequest'
import { formatAmount } from '@/utils/formatAmount'
import { formatPercent } from '@/utils/formatPercent'

const tradeDate = ref('2026-12-22')
const selectedIndustry = ref('SW21-MED')
const selectedMember = ref('')
const requestState = useRequest(async () => {
  const [industries, metrics, members] = await Promise.all([getQuantIndustries(), getQuantMetrics(), getQuantMembers(selectedIndustry.value)])
  return { industries, metrics, members }
})
const membersState = useRequest(getQuantMembers)
const valuesState = useRequest(getQuantMetricValues)
const data = computed(() => requestState.data.value)
const members = computed(() => membersState.data.value ?? data.value?.members ?? [])
const treeData = computed(() => {
  const industries = data.value?.industries ?? []
  const root = industries.find((item) => !item.parentCode)
  return root ? [{ ...root, children: industries.filter((item) => item.parentCode === root.industryCode) }] : []
})
async function selectIndustry(node: QuantIndustry): Promise<void> {
  selectedIndustry.value = node.industryCode
  selectedMember.value = ''
  await membersState.execute(node.industryCode)
}
async function selectMember(member: QuantMember): Promise<void> {
  selectedMember.value = member.code
  await valuesState.execute(tradeDate.value, member.code)
}
function metricName(code: string): string { return data.value?.metrics.find((item) => item.metricCode === code)?.metricName || code }
function metricValue(code: string, value: number | null): string {
  if (value === null) return '--'
  const metric = data.value?.metrics.find((item) => item.metricCode === code)
  if (metric?.unit === 'ratio') return formatPercent(value, 4)
  if (metric?.unit === 'CNY') return formatAmount(value)
  return value.toLocaleString('zh-CN', { maximumFractionDigits: 6 })
}
onMounted(requestState.execute)
</script>

<template>
  <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value" @retry="requestState.execute">
    <div v-if="data" class="quant-catalog-grid">
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">申万行业树</div></template>
        <el-tree :data="treeData" node-key="industryCode" :props="{ label: 'industryName', children: 'children' }" default-expand-all highlight-current :current-node-key="selectedIndustry" @node-click="selectIndustry">
          <template #default="{ data: node }"><span>{{ node.industryName }} <small class="text-muted">{{ node.memberCount }}</small></span></template>
        </el-tree>
      </el-card>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">行业成员 <small>{{ members.length }} 只 · 点击查看当日指标</small></div></template>
        <el-table :data="members" border stripe height="390" highlight-current-row @row-click="selectMember"><el-table-column prop="code" label="代码" width="100" /><el-table-column prop="name" label="名称" min-width="140" /><el-table-column prop="industryCode" label="二级行业" min-width="190" /></el-table>
      </el-card>
    </div>
    <div v-if="data" class="dashboard-grid reconcile-panel quant-catalog-bottom">
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">指标字典 <small>{{ data.metrics.length }} 个 v1 指标</small></div></template>
        <el-table :data="data.metrics" border stripe max-height="460" row-key="metricCode"><el-table-column label="指标" min-width="190"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.metricCode }}</strong><span>{{ row.metricName }}</span></div></template></el-table-column><el-table-column prop="category" label="分类" width="110" /><el-table-column prop="direction" label="方向" width="100" /><el-table-column prop="windowDays" label="窗口" width="80" align="right" /><el-table-column prop="formula" label="公式" min-width="230" /><el-table-column prop="description" label="说明" min-width="300" show-overflow-tooltip /></el-table>
      </el-card>
      <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">单股指标值 <small>{{ selectedMember || '请选择股票' }} · {{ tradeDate }}</small></div></template>
        <el-form inline @submit.prevent="selectedMember && valuesState.execute(tradeDate, selectedMember)"><el-form-item label="交易日"><el-date-picker v-model="tradeDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 155px" /></el-form-item><el-form-item><el-button native-type="submit" :disabled="!selectedMember">查询</el-button></el-form-item></el-form>
        <DataState :loading="valuesState.loading.value" :error="valuesState.error.value" :empty="!valuesState.data.value && !valuesState.loading.value" empty-text="选择行业成员后查看 9 个指标值">
          <el-table :data="valuesState.data.value ?? []" border stripe max-height="340"><el-table-column label="指标" min-width="170"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.metricCode }}</strong><span>{{ metricName(row.metricCode) }}</span></div></template></el-table-column><el-table-column label="值" min-width="160" align="right"><template #default="{ row }">{{ metricValue(row.metricCode, row.value) }}</template></el-table-column></el-table>
        </DataState>
      </el-card>
    </div>
  </DataState>
</template>
