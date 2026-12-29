<script setup lang="ts">
import { computed } from 'vue'

import type { QuantMetric, QuantMetricObservation } from '@/api/quant'
import { formatPercent } from '@/utils/formatPercent'
import { formatQuantMetricValue, metricDirectionLabel, metricNumber } from '@/utils/quantResearch'

const props = defineProps<{ modelValue: boolean; metric?: QuantMetric; observation?: QuantMetricObservation }>()
const emit = defineEmits<{ 'update:modelValue': [boolean] }>()
const hasObservationValue = computed(() => props.observation?.value !== null && props.observation?.value !== undefined)
const thresholdText = computed(() => {
  const item = props.observation
  if (!item?.operator) return ''
  const second = item.threshold2 === null || item.threshold2 === undefined ? '' : ` ～ ${metricNumber(item.threshold2)}`
  return `${item.operator} ${metricNumber(item.threshold1)}${second}`
})
const explanation = computed(() => {
  const item = props.observation
  if (!item) return '选择指标原值、权重或阈值后，这里展示对应的实际观测与比较依据。'
  if (item.operator) {
    const condition = hasObservationValue.value ? `实际值 ${formatQuantMetricValue(props.metric, item.value)} ${thresholdText.value}` : `条件 ${thresholdText.value}；未选择观测标的`
    const result = item.pass === true ? '通过' : item.pass === false ? '未通过' : '判定结果未提供'
    return `${condition} → ${result}${item.pass === null || item.pass === undefined ? '' : '（后端返回）'}。`
  }
  return `方向：${metricDirectionLabel(item.direction ?? props.metric?.direction)}；横截面百分位：${formatPercent(item.percentile)}；规则权重：${item.weight ?? '未提供'}。SCORE 评分项不使用布尔 pass/fail，按规则公式参与评分。`
})
</script>

<template>
  <el-dialog :model-value="modelValue" width="680px" append-to-body destroy-on-close @update:model-value="emit('update:modelValue', $event)">
    <template #header>
      <div class="metric-evidence-title"><strong>{{ metric?.metricName ?? '指标定义未提供' }}</strong><code>{{ metric?.metricCode ?? '--' }}</code></div>
    </template>
    <template v-if="metric">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="计算公式" :span="2"><code>{{ metric.formula || '未提供' }}</code></el-descriptions-item>
        <el-descriptions-item label="说明" :span="2">{{ metric.description || '未提供' }}</el-descriptions-item>
        <el-descriptions-item label="滚动窗口">{{ metric.windowDays }} 个交易日</el-descriptions-item>
        <el-descriptions-item label="方向">{{ metricDirectionLabel(metric.direction) }}（{{ metric.direction }}）</el-descriptions-item>
        <el-descriptions-item label="单位">{{ metric.unit || '未提供' }}</el-descriptions-item>
        <el-descriptions-item label="定义版本">{{ metric.version || '未提供' }}</el-descriptions-item>
        <el-descriptions-item label="频率">未提供</el-descriptions-item>
        <el-descriptions-item label="归一化">由具体规则/计算契约提供；当前指标定义未提供</el-descriptions-item>
      </el-descriptions>
      <el-card v-if="observation" shadow="never" class="metric-evidence-observation" data-testid="metric-observation-evidence">
        <template #header><strong>当前观测与比较依据</strong></template>
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="观测标的">{{ observation.code || '未选择' }} {{ observation.name || '' }}</el-descriptions-item>
          <el-descriptions-item label="数据日期">{{ observation.tradeDate || '未提供' }}</el-descriptions-item>
          <el-descriptions-item label="实际观测值">{{ hasObservationValue ? formatQuantMetricValue(metric, observation.value) : '未提供' }}</el-descriptions-item>
          <el-descriptions-item label="阈值">{{ thresholdText || '不适用 / 未提供' }}</el-descriptions-item>
          <el-descriptions-item label="权重">{{ observation.weight ?? '未提供' }}</el-descriptions-item>
          <el-descriptions-item label="横截面百分位">{{ formatPercent(observation.percentile) }}</el-descriptions-item>
          <el-descriptions-item label="评分贡献分">{{ observation.contributionPoints?.toFixed(4) ?? '未提供' }}</el-descriptions-item>
          <el-descriptions-item label="评分贡献占比">{{ formatPercent(observation.contributionShare) }}</el-descriptions-item>
          <el-descriptions-item label="证据来源" :span="2">{{ observation.sourceLabel || '真实规则/决策响应' }}</el-descriptions-item>
        </el-descriptions>
        <el-alert :title="explanation" :type="observation.pass === false ? 'warning' : 'info'" :closable="false" class="metric-evidence-explanation" />
      </el-card>
      <el-alert v-else title="这是规则定义证据，尚未选择观测标的，不能伪造当前值或通过结果。" type="info" :closable="false" class="metric-evidence-explanation" />
    </template>
    <el-empty v-else description="接口未提供该指标的中文定义与公式" />
    <template v-if="metric" #footer><router-link :to="{ name: 'QuantMetricDetail', params: { metricCode: metric.metricCode } }" @click="emit('update:modelValue', false)"><el-button type="primary">打开完整指标页</el-button></router-link></template>
  </el-dialog>
</template>

<style scoped>
.metric-evidence-title { display: flex; align-items: center; gap: 10px; }
.metric-evidence-title code { color: #728096; font-size: 12px; }
.metric-evidence-observation { margin-top: 16px; }
.metric-evidence-explanation { margin-top: 14px; }
</style>
