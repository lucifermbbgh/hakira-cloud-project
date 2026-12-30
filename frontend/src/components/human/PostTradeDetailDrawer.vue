<script setup lang="ts">
import { computed } from 'vue'

import type { HumanMetric, HumanPostSection, HumanPostTrade, HumanWarning } from '@/api/human'

const props = defineProps<{ modelValue: boolean; data?: HumanPostTrade; section: 'performance' | 'attribution' | 'execution' | 'experience' | null }>()
const emit = defineEmits<{ 'update:modelValue': [boolean] }>()
const visible = computed({ get: () => props.modelValue, set: (value: boolean) => emit('update:modelValue', value) })
const section = computed<HumanPostSection | HumanPostTrade['experience'] | undefined>(() => props.section && props.data ? props.data[props.section] : undefined)
const metrics = computed<HumanMetric[]>(() => section.value && 'metrics' in section.value ? section.value.metrics : [])
const warnings = computed<HumanWarning[]>(() => section.value?.warnings ?? [])
const performance = computed(() => props.data?.performance)
const attribution = computed(() => props.data?.attribution)
const execution = computed(() => props.data?.execution)
const title = computed(() => section.value?.title ?? '评价解释与证据')
const technicalRoute = computed(() => {
  const tab = props.section === 'performance' ? 'evaluation' : props.section === 'attribution' ? 'brinson' : props.section === 'execution' ? 'tca' : 'feedback'
  return { name: 'QuantFeedbackTechnical', query: { tab, accountId: props.data?.accountId, fromDate: props.data?.fromDate, asOfDate: props.data?.asOfDate } }
})
</script>

<template>
  <el-drawer v-model="visible" size="76%" direction="rtl" destroy-on-close :title="title" data-testid="posttrade-detail-drawer">
    <template v-if="data && section">
      <p class="posttrade-detail__headline">{{ section.headline }}</p>
      <el-alert v-if="props.section === 'experience'" title="当前经验只作研究观察，不用于下一笔买入；计算任务完成不等于因子有效。" type="warning" :closable="false" show-icon class="page-notice" />

      <section v-if="metrics.length" class="posttrade-detail__section">
        <h3>全部评价指标</h3>
        <el-table :data="metrics" border stripe row-key="key">
          <el-table-column prop="label" label="指标" min-width="150" />
          <el-table-column prop="value" label="结果" min-width="130" />
          <el-table-column prop="description" label="这代表什么" min-width="280" show-overflow-tooltip />
          <el-table-column prop="sampleText" label="样本口径" min-width="130"><template #default="{ row }">{{ row.sampleText || '见说明' }}</template></el-table-column>
        </el-table>
      </section>

      <template v-if="props.section === 'performance' && 'dataQualityText' in section">
        <el-descriptions :column="1" border class="posttrade-detail__block"><el-descriptions-item label="样本与数据质量">{{ performance?.sampleText }}；{{ performance?.dataQualityText }}</el-descriptions-item></el-descriptions>
      </template>

      <template v-if="props.section === 'attribution' && 'sectors' in section">
        <section class="posttrade-detail__section"><h3>行业与现金贡献</h3><el-table :data="attribution?.sectors ?? []" border stripe row-key="name"><el-table-column prop="name" label="行业或现金" min-width="110" /><el-table-column prop="weightContribution" label="行业配置" min-width="110" /><el-table-column prop="selectionContribution" label="选股贡献" min-width="110" /><el-table-column prop="interactionContribution" label="交互贡献" min-width="110" /><el-table-column prop="totalContribution" label="合计贡献" min-width="110" /><el-table-column prop="averagePortfolioWeight" label="组合平均占比" min-width="125" /><el-table-column prop="averageBenchmarkWeight" label="参考基准占比" min-width="125" /></el-table></section>
        <el-descriptions :column="1" border class="posttrade-detail__block"><el-descriptions-item label="实际覆盖">{{ attribution?.coverageText }}</el-descriptions-item><el-descriptions-item label="比较基准">{{ attribution?.benchmarkText }}，不是官方指数或可交易产品</el-descriptions-item><el-descriptions-item label="计算方法">{{ attribution?.methodText }}</el-descriptions-item></el-descriptions>
      </template>

      <template v-if="props.section === 'execution' && 'policySummaries' in section">
        <section class="posttrade-detail__section"><h3>不同执行方式</h3><el-table :data="execution?.policySummaries ?? []" border stripe row-key="label"><el-table-column prop="label" label="执行方式" min-width="180" /><el-table-column label="委托 / 成交 / 撤单" min-width="150"><template #default="{ row }">{{ row.orderCount }} / {{ row.filledOrderCount }} / {{ row.cancelledOrderCount }}</template></el-table-column><el-table-column prop="orderFillRate" label="成单率" min-width="100" /><el-table-column prop="quantityFillRate" label="数量成交率" min-width="120" /><el-table-column prop="feeAmount" label="费用" min-width="120" /><el-table-column prop="slippageText" label="滑点判断" min-width="240" show-overflow-tooltip /></el-table></section>
        <el-alert v-if="execution?.note" :title="execution.note" type="info" :closable="false" class="posttrade-detail__block" />
      </template>

      <template v-if="props.section === 'experience' && 'details' in section">
        <div class="experience-details"><article v-for="item in section.details" :key="item.label"><div class="experience-details__title"><h3>{{ item.label }}</h3><el-tag type="warning">{{ item.statusText }}</el-tag></div><p>{{ item.description }}</p><dl><div><dt>短期观察</dt><dd>{{ item.h5SignalText || '暂无结果' }}</dd></div><div><dt>较长观察</dt><dd>{{ item.h20Text || '暂无结果' }}</dd></div><div><dt>样本覆盖</dt><dd>{{ item.coverageText || '暂无覆盖说明' }}</dd></div></dl><p class="experience-details__summary">{{ item.summaryText }}</p><strong>{{ item.usableForDecision ? '已通过使用评审' : '不用于下一笔买入' }}</strong></article></div>
      </template>

      <section v-if="warnings.length" class="posttrade-detail__section"><h3>阅读这些结果时要注意</h3><div class="posttrade-warnings"><article v-for="warning in warnings" :key="`${warning.source}-${warning.text}`"><strong>{{ warning.source || '口径说明' }} · {{ warning.text }}</strong><p>{{ warning.whatToDo || '请结合原始证据理解。' }}</p></article></div></section>
      <section class="posttrade-detail__section"><h3>事实来源</h3><div class="posttrade-evidence"><article v-for="item in data.evidenceRefs" :key="item.id"><strong>{{ item.label }}</strong><p>{{ item.summary }}</p></article></div></section>
      <div class="posttrade-detail__actions"><router-link :to="technicalRoute"><el-button>打开对应研究证据</el-button></router-link><span>仅供技术与审计复核；原始代码和编号不会出现在默认评价页。</span></div>
      <el-collapse><el-collapse-item title="本区块技术详情（原始字段与编号）" name="technical"><pre class="json-panel">{{ JSON.stringify(data.technicalDetails, null, 2) }}</pre></el-collapse-item></el-collapse>
    </template>
  </el-drawer>
</template>

<style scoped>
.posttrade-detail__headline { margin: 0 0 20px; color: #31425f; font-size: 16px; line-height: 1.85; }
.posttrade-detail__section { margin-top: 24px; }
.posttrade-detail__section h3 { margin: 0 0 12px; font-size: 16px; }
.posttrade-detail__block { margin-top: 16px; }
.posttrade-warnings { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
.posttrade-warnings article { padding: 14px; border-radius: 8px; background: #fff9ef; }
.posttrade-warnings p, .posttrade-evidence p { margin: 6px 0 0; color: #6b675e; line-height: 1.65; }
.posttrade-evidence { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.posttrade-evidence article { padding: 14px; border: 1px solid var(--app-border); border-radius: 8px; }
.experience-details { display: flex; flex-direction: column; gap: 14px; }
.experience-details > article { padding: 18px; border: 1px solid #ead9b8; border-radius: 10px; background: #fffcf6; }
.experience-details__title { display: flex; align-items: center; justify-content: space-between; }
.experience-details__title h3 { margin: 0; }
.experience-details dl > div { display: grid; grid-template-columns: 90px 1fr; gap: 12px; margin: 10px 0; }
.experience-details dt { color: var(--app-muted); }
.experience-details dd { margin: 0; }
.experience-details__summary { color: #6a6255; line-height: 1.7; }
.posttrade-detail__actions { display: flex; align-items: center; gap: 14px; margin: 24px 0 16px; }
.posttrade-detail__actions > span { color: var(--app-muted); font-size: 12px; }
@media (max-width: 1000px) { .posttrade-warnings, .posttrade-evidence { grid-template-columns: 1fr; } }
</style>
