<script setup lang="ts">
import { computed } from 'vue'

import type { FactorValidationEvidence } from '@/api/feedback'
import DataState from '@/components/common/DataState.vue'
import FeedbackWarnings from '@/components/feedback/FeedbackWarnings.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { formatPercent } from '@/utils/formatPercent'
import { formatMetricNumber } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ evidence: FactorValidationEvidence[]; loading?: boolean; error?: string }>(), { loading: false, error: '' })
const emit = defineEmits<{ retry: [] }>()
function horizon(row: FactorValidationEvidence, days: number) {
  return row.validation.horizonSummaries.find((item) => item.horizonDays === days)
}
function horizonReasons(row: FactorValidationEvidence, days: number): string {
  return Object.keys(horizon(row, days)?.reasons ?? {}).join(' / ') || '未提供'
}
const statuses = computed(() => [...new Set(props.evidence.map((item) => item.validation.sampleStatus))])
const first = computed(() => props.evidence[0])
const h5 = computed(() => first.value?.validation.horizonSummaries.find((item) => item.horizonDays === 5))
const h20Reasons = computed(() => {
  const reasons = first.value?.validation.horizonSummaries.find((item) => item.horizonDays === 20)?.reasons ?? {}
  return Object.keys(reasons).join(' / ') || '未提供'
})
const headline = computed(() => {
  if (!first.value) return '反馈因子验证证据未提供'
  const coverage = Math.min(...props.evidence.map((item) => item.panel.coverageRatio))
  return `反馈因子验证 ${statuses.value.join(' / ')}：h20 ${h20Reasons.value} · 覆盖率 ${formatPercent(coverage)} · h5 ${h5.value?.nDates ?? 0} 日 / ${h5.value?.nObs ?? 0} 观测`
})
</script>

<template>
  <DataState :loading="props.loading" :error="props.error" :empty="props.evidence.length === 0 && !props.loading" empty-text="未找到反馈因子验证证据；不能据此推断因子有效" @retry="emit('retry')">
    <el-alert type="warning" :closable="false" class="factor-validation-alert" data-testid="factor-validation-alert">
      <template #title><strong>{{ headline }}</strong></template>
      <div>探索性研究 / 样本不足，不能显示为“有效因子”或晋级生产。计算任务 SUCCESS 只表示已跑完，不代表统计有效。当前仅 20D，不伪造 5D/60D 或分页。</div>
    </el-alert>
    <el-card class="panel-card factor-evidence-card" shadow="never">
      <template #header><div class="panel-title"><span>反馈因子验证证据</span><small>3 个反馈候选因子 · 非生产规则</small></div></template>
      <el-table :data="props.evidence" border stripe row-key="validation.validationId">
        <el-table-column label="因子" min-width="190"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.panel.metricName }}</strong><span>{{ row.validation.metricCode }}</span></div></template></el-table-column>
        <el-table-column label="顶层状态" width="140"><template #default="{ row }"><StatusTag :status="row.validation.sampleStatus" /></template></el-table-column>
        <el-table-column label="覆盖率" width="110" align="right"><template #default="{ row }">{{ formatPercent(row.panel.coverageRatio) }}<div class="factor-subtext">{{ row.panel.okCount }} / {{ row.panel.rowCount }}</div></template></el-table-column>
        <el-table-column label="h5 观测" width="130"><template #default="{ row }">{{ horizon(row, 5)?.nDates ?? 0 }} 日 / {{ horizon(row, 5)?.nObs ?? 0 }} 条</template></el-table-column>
        <el-table-column label="h5 RankIC" width="110" align="right"><template #default="{ row }">{{ formatMetricNumber(horizon(row, 5)?.meanRankIc, 4) }}</template></el-table-column>
        <el-table-column label="h20 结果" min-width="180"><template #default="{ row }"><span>INSUFFICIENT</span><div class="factor-subtext">{{ horizonReasons(row, 20) }}</div></template></el-table-column>
        <el-table-column label="验证 ID" min-width="210"><template #default="{ row }"><span class="entry-id">{{ row.validation.validationId }}</span></template></el-table-column>
      </el-table>
      <el-collapse class="factor-limitations">
        <el-collapse-item title="展开全部验证警告与数据限制" name="limitations">
          <div v-for="item in props.evidence" :key="item.validation.validationId" class="factor-limitation-group">
            <strong>{{ item.panel.metricName }} · {{ item.validation.validationId }}</strong>
            <FeedbackWarnings :items="[...item.validation.warnings, ...item.validation.limitations, ...item.panel.warnings, ...item.panel.limitations]" title="完整 warnings / limitations" />
          </div>
        </el-collapse-item>
      </el-collapse>
    </el-card>
  </DataState>
</template>

<style scoped>
.factor-validation-alert { margin-bottom: 18px; }
.factor-evidence-card { margin-bottom: 18px; }
.factor-subtext { margin-top: 4px; color: var(--app-muted); font-size: 11px; }
.factor-limitations { margin-top: 14px; }
.factor-limitation-group + .factor-limitation-group { margin-top: 18px; }
</style>
