<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'

import type { QuantMetric } from '@/api/quant'

const props = defineProps<{ metric: QuantMetric }>()
const emit = defineEmits<{ observeDays: [number] }>()
const queryDays = ref(90)
const draft = reactive({ windowDays: 1, inputFields: '', direction: '', normalization: '', frequency: '', version: '' })
function reset(): void {
  draft.windowDays = props.metric.windowDays
  draft.inputFields = ''
  draft.direction = props.metric.direction
  draft.normalization = ''
  draft.frequency = ''
  draft.version = props.metric.version
}
watch(() => props.metric.metricCode, reset, { immediate: true })
const preview = computed(() => JSON.stringify({
  baseMetricCode: props.metric.metricCode,
  windowDays: draft.windowDays,
  inputFields: draft.inputFields.split(',').map((item) => item.trim()).filter(Boolean),
  direction: draft.direction || null,
  normalization: draft.normalization || null,
  frequency: draft.frequency || null,
  version: draft.version || null,
}, null, 2))
</script>

<template>
  <section class="metric-parameter-editor" data-testid="metric-parameter-editor">
    <el-alert title="参数草稿可以编辑，但不会修改后端指标定义，也不会重算或篡改已返回的观测值。保存/复用实例等待后端契约，不写入浏览器伪实例。" type="warning" :closable="false" class="page-notice" />
    <el-form label-position="top" @submit.prevent>
      <div class="metric-parameter-grid">
        <el-form-item label="滚动窗口 windowDays"><el-input-number v-model="draft.windowDays" :min="1" :max="366" style="width: 100%" /></el-form-item>
        <el-form-item label="输入字段（逗号分隔，未提供）"><el-input v-model="draft.inputFields" placeholder="例如 close, amount；仅作为配置草稿" /></el-form-item>
        <el-form-item label="方向"><el-select v-model="draft.direction" style="width: 100%"><el-option label="越高越优 HIGHER" value="HIGHER" /><el-option label="越低越优 LOWER" value="LOWER" /><el-option label="中性 NEUTRAL" value="NEUTRAL" /></el-select></el-form-item>
        <el-form-item label="归一化（未提供）"><el-select v-model="draft.normalization" placeholder="未指定" clearable style="width: 100%"><el-option label="横截面百分位 CROSS_SECTION_PERCENTILE" value="CROSS_SECTION_PERCENTILE" /><el-option label="Z-SCORE" value="Z_SCORE" /><el-option label="MIN-MAX" value="MIN_MAX" /></el-select></el-form-item>
        <el-form-item label="频率（未提供）"><el-select v-model="draft.frequency" placeholder="未指定" clearable style="width: 100%"><el-option label="日频 DAILY" value="DAILY" /><el-option label="周频 WEEKLY" value="WEEKLY" /><el-option label="月频 MONTHLY" value="MONTHLY" /><el-option label="盘中 INTRADAY" value="INTRADAY" /></el-select></el-form-item>
        <el-form-item label="目标版本（草稿）"><el-input v-model="draft.version" /></el-form-item>
      </div>
      <el-form-item label="实例参数预览（未保存）"><el-input :model-value="preview" type="textarea" :rows="9" readonly /></el-form-item>
      <div class="metric-parameter-actions">
        <el-button @click="reset">重置为真实定义</el-button>
        <el-button type="primary" disabled data-testid="metric-save-instance" title="等待后端指标实例保存/复用契约">保存 / 复用实例（待接口）</el-button>
      </div>
    </el-form>
    <el-divider />
    <el-form inline @submit.prevent>
      <el-form-item label="实际观测区间（天）"><el-input-number v-model="queryDays" :min="7" :max="366" @change="emit('observeDays', queryDays)" /></el-form-item>
      <span class="text-muted">只改变序列查询的 from/to，不改变指标的滚动计算窗口。</span>
    </el-form>
  </section>
</template>

<style scoped>
.metric-parameter-grid { display: grid; grid-template-columns: repeat(3, minmax(180px, 1fr)); gap: 0 16px; }
.metric-parameter-actions { display: flex; justify-content: flex-end; gap: 10px; }
@media (max-width: 900px) { .metric-parameter-grid { grid-template-columns: 1fr; } }
</style>
