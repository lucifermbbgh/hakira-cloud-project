<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import type { QuantIndustry, QuantMetric, QuantMetricObservation, QuantRule, QuantRuleItem, QuantRunDetail } from '@/api/quant'
import StatusTag from '@/components/common/StatusTag.vue'
import QuantMetricEvidenceDialog from '@/components/quant/QuantMetricEvidenceDialog.vue'
import QuantRuleEditor from '@/components/quant/QuantRuleEditor.vue'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ rules: QuantRule[]; metrics: QuantMetric[]; industries: QuantIndustry[]; canManage: boolean }>()
const emit = defineEmits<{ select: [string]; saved: [string]; run: [QuantRunDetail] }>()
const route = useRoute()
const router = useRouter()
const selectedRule = computed(() => props.rules.find((rule) => rule.ruleId === String(route.params.ruleId)))
const metricDialogVisible = ref(false)
const dialogMetric = ref<QuantMetric>()
const dialogObservation = ref<QuantMetricObservation>()
function industryName(code: string): string { return props.industries.find((item) => item.industryCode === code)?.industryName ?? '中文行业名未提供' }
function metricName(code: string): string { return props.metrics.find((item) => item.metricCode === code)?.metricName ?? '中文指标名未提供' }
function actionText(rule: QuantRule): string {
  if (rule.ruleType === 'SCORE') return `同日横截面百分位加权评分，按综合分取 Top ${rule.topN ?? '--'}。`
  if (rule.ruleType === 'TRIGGER') return `逐项判断阈值条件，以 ${rule.logicOp} 组合命中结果。`
  return '当前接口未提供该类型的动作定义。'
}
function openCondition(item: QuantRuleItem): void {
  if (!selectedRule.value) return
  dialogMetric.value = props.metrics.find((metric) => metric.metricCode === item.metricCode)
  dialogObservation.value = { weight: item.weight, operator: item.operator, threshold1: item.threshold1, threshold2: item.threshold2, sourceLabel: `${selectedRule.value.ruleName} · 规则定义；未选择观测标的` }
  metricDialogVisible.value = true
}
function choose(ruleId: string): void {
  emit('select', ruleId)
  if (ruleId) void router.push({ name: 'QuantRuleDetail', params: { ruleId } })
}
function saved(ruleId: string): void {
  emit('saved', ruleId)
  if (ruleId) void router.push({ name: 'QuantRuleDetail', params: { ruleId } })
}
</script>

<template>
  <section v-if="selectedRule" data-testid="quant-rule-detail">
    <div class="detail-back"><router-link :to="{ name: 'QuantRules' }">← 返回规则目录</router-link><span>独立规则详情 / {{ selectedRule.ruleName }}</span></div>
    <el-card class="panel-card" shadow="never">
      <template #header><div class="panel-title">{{ selectedRule.ruleName }} <small>{{ selectedRule.ruleId }} · v{{ selectedRule.version }}</small></div></template>
      <div class="rule-detail-actions"><router-link :to="{ name: 'QuantRuleHits', query: { ruleId: selectedRule.ruleId } }"><el-button type="primary">查看该规则命中清单</el-button></router-link><router-link :to="{ name: 'QuantRuns', query: { ruleId: selectedRule.ruleId } }"><el-button>查看该规则运行任务</el-button></router-link></div>
      <el-descriptions :column="3" border size="small">
        <el-descriptions-item label="类型">{{ selectedRule.ruleType }}</el-descriptions-item>
        <el-descriptions-item label="行业">{{ industryName(selectedRule.industryCode) }}（{{ selectedRule.industryCode }}）</el-descriptions-item>
        <el-descriptions-item label="逻辑 / TopN">{{ selectedRule.ruleType === 'TRIGGER' ? selectedRule.logicOp : selectedRule.topN ?? '--' }}</el-descriptions-item>
        <el-descriptions-item label="说明" :span="3">{{ selectedRule.description || '--' }}</el-descriptions-item>
        <el-descriptions-item label="动作" :span="3">{{ actionText(selectedRule) }}</el-descriptions-item>
        <el-descriptions-item label="退出定义" :span="3">当前规则实体未提供退出定义；Decision 360 中冻结的退出参数不冒充该字段。</el-descriptions-item>
        <el-descriptions-item label="创建">{{ selectedRule.createdBy || '--' }} · {{ formatDateTime(selectedRule.createdAt) }}</el-descriptions-item>
        <el-descriptions-item label="更新">{{ formatDateTime(selectedRule.updatedAt) }}</el-descriptions-item>
        <el-descriptions-item label="当前版本">v{{ selectedRule.version }} · <StatusTag :status="selectedRule.status" /></el-descriptions-item>
      </el-descriptions>
      <div class="coverage-toolbar reconcile-panel"><strong>条件与参数（点击指标、权重或阈值复核）</strong><span class="text-muted">定义与当前观测分开</span></div>
      <el-table :data="selectedRule.items" border stripe>
        <el-table-column prop="seq" label="#" width="60" align="right" />
        <el-table-column label="指标（中文名 / 代码）" min-width="210"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ metricName(row.metricCode) }}（{{ row.metricCode }}）</el-button></template></el-table-column>
        <el-table-column v-if="selectedRule.ruleType === 'SCORE'" label="权重" width="110" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.weight ?? '--' }}</el-button></template></el-table-column>
        <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" prop="operator" label="运算符" width="100" />
        <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" label="阈值 1" width="120" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.threshold1 ?? '--' }}</el-button></template></el-table-column>
        <el-table-column v-if="selectedRule.ruleType === 'TRIGGER'" label="阈值 2" width="120" align="right"><template #default="{ row }"><el-button link type="primary" @click="openCondition(row)">{{ row.threshold2 ?? '--' }}</el-button></template></el-table-column>
      </el-table>
    </el-card>
    <el-collapse class="reconcile-panel">
      <el-collapse-item title="规则维护（创建、升级版本与手动运行）" name="editor">
        <QuantRuleEditor :rules="props.rules" :metrics="props.metrics" :industries="props.industries" :selected-rule-id="selectedRule.ruleId" :can-manage="props.canManage" @select="choose" @saved="saved" @run="emit('run', $event)" />
      </el-collapse-item>
    </el-collapse>
    <QuantMetricEvidenceDialog v-model="metricDialogVisible" :metric="dialogMetric" :observation="dialogObservation" />
  </section>
  <el-result v-else icon="warning" title="规则不存在" sub-title="请返回规则目录选择真实规则"><template #extra><router-link :to="{ name: 'QuantRules' }"><el-button type="primary">返回规则目录</el-button></router-link></template></el-result>
</template>

<style scoped>
.detail-back { display: flex; align-items: center; gap: 14px; margin-bottom: 16px; color: #7a8798; font-size: 13px; }
.rule-detail-actions { display: flex; justify-content: flex-end; gap: 10px; margin-bottom: 14px; }
.rule-detail-actions a + a { margin-left: 10px; }
</style>
