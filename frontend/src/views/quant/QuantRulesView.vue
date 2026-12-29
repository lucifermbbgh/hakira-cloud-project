<script setup lang="ts">
import { computed, ref } from 'vue'

import type { QuantIndustry, QuantMetric, QuantRule, QuantRunDetail } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import QuantRunDashboard from '@/components/quant/QuantRunDashboard.vue'
import QuantRuleEditor from '@/components/quant/QuantRuleEditor.vue'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{
  rules: QuantRule[]
  metrics: QuantMetric[]
  industries: QuantIndustry[]
  selectedRuleId: string
  canManage: boolean
}>()
const emit = defineEmits<{ select: [string]; saved: [string]; run: [QuantRunDetail] }>()
const selectedType = ref('ALL')
const filteredRules = computed(() => props.rules.filter((rule) => selectedType.value === 'ALL' || rule.ruleType === selectedType.value))
const selectedRule = computed(() => props.rules.find((rule) => rule.ruleId === props.selectedRuleId))
function typeCount(type: string): number { return props.rules.filter((rule) => rule.ruleType === type).length }
function choose(ruleId: string): void { emit('select', ruleId) }
function changeType(): void {
  if (selectedRule.value && filteredRules.value.some((rule) => rule.ruleId === selectedRule.value?.ruleId)) return
  choose(filteredRules.value[0]?.ruleId ?? '')
}
function actionText(rule: QuantRule): string {
  if (rule.ruleType === 'SCORE') return `同日横截面百分位加权评分，按综合分取 Top ${rule.topN ?? '--'}。`
  if (rule.ruleType === 'TRIGGER') return `逐项判断阈值条件，以 ${rule.logicOp} 组合命中结果。`
  return '当前接口未提供该类型的动作定义。'
}
</script>

<template>
  <section data-testid="quant-rules-page">
    <el-alert title="规则库先展示定义、版本、运行历史与逐项命中证据；维护与运行需要 QUANT_MANAGE，并由用户明确操作，不会因浏览页面自动执行。" type="info" :closable="false" class="page-notice" />
    <div class="coverage-toolbar">
      <el-radio-group v-model="selectedType" data-testid="rule-type-filter" @change="changeType">
        <el-radio-button value="ALL">全部 {{ props.rules.length }}</el-radio-button>
        <el-radio-button value="SCORE">SCORE {{ typeCount('SCORE') }}</el-radio-button>
        <el-radio-button value="TRIGGER">TRIGGER {{ typeCount('TRIGGER') }}</el-radio-button>
        <el-radio-button value="EXIT">EXIT {{ typeCount('EXIT') }}</el-radio-button>
      </el-radio-group>
      <span class="text-muted">规则版本与运行版本分别留痕</span>
    </div>
    <DataState :empty="filteredRules.length === 0" :empty-text="selectedType === 'EXIT' ? '当前没有独立 EXIT 规则实体；决策快照中的退出策略不等同于 EXIT 规则。' : '该分类暂无规则'">
      <div class="quant-rule-library">
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">规则目录 <small>{{ filteredRules.length }} 条</small></div></template>
          <el-table :data="filteredRules" border stripe highlight-current-row row-key="ruleId" @row-click="(row: QuantRule) => choose(row.ruleId)">
            <el-table-column label="规则" min-width="240"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.ruleName }}</strong><span class="entry-id">{{ row.ruleId }}</span></div></template></el-table-column>
            <el-table-column prop="ruleType" label="类型" width="95" />
            <el-table-column prop="version" label="版本" width="70" align="right" />
            <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          </el-table>
        </el-card>
        <el-card v-if="selectedRule" class="panel-card" shadow="never">
          <template #header><div class="panel-title">{{ selectedRule.ruleName }} <small>{{ selectedRule.ruleId }} · v{{ selectedRule.version }}</small></div></template>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="类型">{{ selectedRule.ruleType }}</el-descriptions-item>
            <el-descriptions-item label="行业">{{ selectedRule.industryCode }}</el-descriptions-item>
            <el-descriptions-item label="逻辑 / TopN">{{ selectedRule.ruleType === 'TRIGGER' ? selectedRule.logicOp : selectedRule.topN ?? '--' }}</el-descriptions-item>
            <el-descriptions-item label="说明" :span="3">{{ selectedRule.description || '--' }}</el-descriptions-item>
            <el-descriptions-item label="动作" :span="3">{{ actionText(selectedRule) }}</el-descriptions-item>
            <el-descriptions-item label="创建">{{ selectedRule.createdBy || '--' }} · {{ formatDateTime(selectedRule.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="更新">{{ formatDateTime(selectedRule.updatedAt) }}</el-descriptions-item>
            <el-descriptions-item label="当前状态"><StatusTag :status="selectedRule.status" /></el-descriptions-item>
          </el-descriptions>
          <div class="coverage-toolbar reconcile-panel"><strong>条件与参数</strong><span class="text-muted">SCORE 使用权重，TRIGGER 使用阈值；退出策略请在决策快照中复核</span></div>
          <el-table :data="selectedRule.items" border stripe>
            <el-table-column prop="seq" label="#" width="60" align="right" />
            <el-table-column prop="metricCode" label="指标" min-width="180" />
            <el-table-column v-if="selectedRule.ruleType === 'SCORE'" prop="weight" label="权重" width="110" align="right" />
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" prop="operator" label="运算符" width="100" />
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" prop="threshold1" label="阈值 1" width="120" align="right" />
            <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" label="阈值 2" width="120" align="right"><template #default="{ row }">{{ row.threshold2 ?? '--' }}</template></el-table-column>
          </el-table>
        </el-card>
      </div>
      <template v-if="selectedRule">
        <div class="reconcile-panel">
          <h3>运行历史与命中证据</h3>
          <QuantRunDashboard :key="selectedRule.ruleId" :rules="[selectedRule]" :rule-id="selectedRule.ruleId" run-id="" :refresh-key="0" @select-rule="choose" />
        </div>
        <el-collapse class="reconcile-panel">
          <el-collapse-item title="规则维护（创建、升级版本与手动运行）" name="editor">
            <QuantRuleEditor :rules="props.rules" :metrics="props.metrics" :industries="props.industries" :selected-rule-id="props.selectedRuleId" :can-manage="props.canManage" @select="choose" @saved="emit('saved', $event)" @run="emit('run', $event)" />
          </el-collapse-item>
        </el-collapse>
      </template>
    </DataState>
  </section>
</template>

<style scoped>
.quant-rule-library { display: grid; grid-template-columns: minmax(400px, .8fr) minmax(560px, 1.2fr); gap: 18px; align-items: start; }
h3 { margin: 0 0 14px; font-size: 16px; }
@media (max-width: 1200px) { .quant-rule-library { grid-template-columns: 1fr; } }
</style>
