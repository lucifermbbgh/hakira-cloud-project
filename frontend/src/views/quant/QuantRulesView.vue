<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import type { QuantIndustry, QuantRule } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ rules: QuantRule[]; industries: QuantIndustry[] }>()
const emit = defineEmits<{ select: [string] }>()
const router = useRouter()
const selectedType = ref('ALL')
const selectedIndustries = ref<string[]>([])
const selectedStatuses = ref<string[]>([])
const ruleKeyword = ref('')
const filteredRules = computed(() => props.rules.filter((rule) => {
  if (selectedType.value !== 'ALL' && rule.ruleType !== selectedType.value) return false
  if (selectedIndustries.value.length && !selectedIndustries.value.includes(rule.industryCode)) return false
  if (selectedStatuses.value.length && !selectedStatuses.value.includes(rule.status)) return false
  const query = ruleKeyword.value.trim().toLowerCase()
  return !query || [rule.ruleName, rule.ruleId, rule.description].some((value) => value.toLowerCase().includes(query))
}))
const statusOptions = computed(() => [...new Set(props.rules.map((rule) => rule.status).filter(Boolean))])
function typeCount(type: string): number { return props.rules.filter((rule) => rule.ruleType === type).length }
function industryName(code: string): string { return props.industries.find((item) => item.industryCode === code)?.industryName ?? '中文行业名未提供' }
function openRule(ruleId: string): void {
  emit('select', ruleId)
  void router.push({ name: 'QuantRuleDetail', params: { ruleId } })
}
function reset(): void {
  ruleKeyword.value = ''
  selectedType.value = 'ALL'
  selectedIndustries.value = []
  selectedStatuses.value = []
}
</script>

<template>
  <section data-testid="quant-rules-page">
    <el-alert title="规则目录与规则详情已分离。这里用于组合筛选和选择规则；条件、动作、退出与版本在独立详情页展示，命中审查和运行任务不再堆在目录下方。" type="info" :closable="false" class="page-notice" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent>
        <el-form-item label="搜索规则"><el-input v-model="ruleKeyword" clearable placeholder="中文名称、规则 ID 或描述" style="width: 260px" /></el-form-item>
        <el-form-item label="行业（多选）"><el-select v-model="selectedIndustries" multiple filterable collapse-tags clearable style="width: 230px"><el-option v-for="industry in props.industries" :key="industry.industryCode" :label="industry.industryName" :value="industry.industryCode" /></el-select></el-form-item>
        <el-form-item label="状态（多选）"><el-select v-model="selectedStatuses" multiple collapse-tags clearable style="width: 180px"><el-option v-for="status in statusOptions" :key="status" :label="status" :value="status" /></el-select></el-form-item>
        <el-form-item><el-radio-group v-model="selectedType" data-testid="rule-type-filter"><el-radio-button value="ALL">全部 {{ props.rules.length }}</el-radio-button><el-radio-button value="SCORE">SCORE {{ typeCount('SCORE') }}</el-radio-button><el-radio-button value="TRIGGER">TRIGGER {{ typeCount('TRIGGER') }}</el-radio-button><el-radio-button value="EXIT">EXIT {{ typeCount('EXIT') }}</el-radio-button></el-radio-group></el-form-item>
        <el-form-item><el-button @click="reset">重置筛选</el-button></el-form-item>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <template #header><div class="panel-title">规则目录 <small>{{ filteredRules.length }} / {{ props.rules.length }} 条 · 点击进入独立详情</small></div></template>
      <DataState :empty="filteredRules.length === 0" :empty-text="selectedType === 'EXIT' ? '当前没有独立 EXIT 规则实体；决策快照中的退出策略不等同于 EXIT 规则。' : '没有符合搜索与筛选条件的规则'">
        <el-table :data="filteredRules" border stripe row-key="ruleId" @row-click="(row: QuantRule) => openRule(row.ruleId)">
          <el-table-column label="规则（中文名 / ID）" min-width="270"><template #default="{ row }"><div class="subject-cell"><el-button link type="primary" class="catalog-link" @click.stop="openRule(row.ruleId)">{{ row.ruleName }}</el-button><span class="entry-id">{{ row.ruleId }}</span></div></template></el-table-column>
          <el-table-column prop="ruleType" label="类型" width="100" />
          <el-table-column label="适用行业" min-width="170"><template #default="{ row }">{{ industryName(row.industryCode) }}（{{ row.industryCode }}）</template></el-table-column>
          <el-table-column prop="version" label="版本" width="80" align="right" />
          <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column label="更新时间" min-width="170"><template #default="{ row }">{{ formatDateTime(row.updatedAt) }}</template></el-table-column>
          <el-table-column label="操作" width="130"><template #default="{ row }"><el-button link type="primary" :data-testid="`rule-detail-${row.ruleId}`" @click.stop="openRule(row.ruleId)">查看规则</el-button></template></el-table-column>
        </el-table>
      </DataState>
    </el-card>
  </section>
</template>

<style scoped>
.catalog-link { height: auto; padding: 0; justify-content: flex-start; font-weight: 600; }
</style>
