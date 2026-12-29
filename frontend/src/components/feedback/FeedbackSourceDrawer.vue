<script setup lang="ts">
import { computed } from 'vue'

import type { FeedbackReview, FeedbackSummary } from '@/api/feedback'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import { formatPercent } from '@/utils/formatPercent'

const props = defineProps<{ modelValue: boolean; summary?: FeedbackSummary; reviews: FeedbackReview[]; loading: boolean; error: string }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; retry: [] }>()
const visible = computed({ get: () => props.modelValue, set: (value: boolean) => emit('update:modelValue', value) })
</script>

<template>
  <el-drawer v-model="visible" size="82%" direction="rtl" destroy-on-close :title="props.summary ? `${props.summary.scopeId} · 来源 review 追溯` : '来源 review 追溯'" data-testid="feedback-source-drawer">
    <template v-if="props.summary">
      <el-descriptions :column="2" border size="small" class="source-summary">
        <el-descriptions-item label="范围">{{ props.summary.scopeType }} / {{ props.summary.scopeId }}</el-descriptions-item>
        <el-descriptions-item label="窗口 / asOf">{{ props.summary.windowDays }}D / {{ props.summary.asOfDate }}</el-descriptions-item>
        <el-descriptions-item label="覆盖日期">{{ props.summary.fromDate }} 至 {{ props.summary.toDate }}</el-descriptions-item>
        <el-descriptions-item label="样本数">{{ props.summary.sampleCount }}</el-descriptions-item>
        <el-descriptions-item label="来源摘要" :span="2"><span class="entry-id">{{ props.summary.sourceDigest }}</span></el-descriptions-item>
      </el-descriptions>
      <el-alert title="这些已闭合 review 是当前反馈指标的事实来源；不包含未闭合持仓，也不代表当时已经完成可见。只读查询，未提供额外分页。" type="info" :closable="false" class="page-notice" />
      <DataState :loading="props.loading" :error="props.error" :empty="props.reviews.length === 0 && !props.loading" empty-text="没有来源 review" @retry="emit('retry')">
        <el-table :data="props.reviews" border stripe row-key="reviewId" max-height="650">
          <el-table-column label="review / decision" min-width="235"><template #default="{ row }"><div class="subject-cell"><span class="entry-id">{{ row.reviewId }}</span><router-link :to="{ name: 'QuantDecisions', query: { type: 'BUY', decisionId: row.decisionId } }" class="entry-id">{{ row.decisionId }}</router-link></div></template></el-table-column>
          <el-table-column prop="reviewDate" label="复盘日" width="110" />
          <el-table-column label="净盈亏" width="115" align="right"><template #default="{ row }"><MoneyText :value="row.netPnl" signed /></template></el-table-column>
          <el-table-column label="买入金额 / 费" width="145" align="right"><template #default="{ row }"><MoneyText :value="row.buyAmount" /> / <MoneyText :value="row.buyFees" /></template></el-table-column>
          <el-table-column label="净收益率" width="105" align="right"><template #default="{ row }">{{ formatPercent(row.netReturn) }}</template></el-table-column>
          <el-table-column prop="exitReason" label="退出原因" width="115" />
          <el-table-column label="盈利" width="80"><template #default="{ row }"><el-tag :type="row.win ? 'success' : 'danger'">{{ row.win ? '是' : '否' }}</el-tag></template></el-table-column>
          <el-table-column label="整笔 review 净盈亏" width="145" align="right"><template #default="{ row }"><MoneyText :value="row.reviewNetPnl" signed /></template></el-table-column>
          <el-table-column prop="source" label="来源" min-width="180" show-overflow-tooltip />
        </el-table>
      </DataState>
    </template>
  </el-drawer>
</template>

<style scoped>
.source-summary { margin-bottom: 16px; }
</style>
