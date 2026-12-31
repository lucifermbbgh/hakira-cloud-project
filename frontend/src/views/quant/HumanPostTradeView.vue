<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { getHumanPostTrade } from '@/api/human'
import DataState from '@/components/common/DataState.vue'
import HumanEvaluationJourney from '@/components/human/HumanEvaluationJourney.vue'
import PostTradeDetailDrawer from '@/components/human/PostTradeDetailDrawer.vue'
import PostTradeNarrative from '@/components/human/PostTradeNarrative.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const route = useRoute()
const accountStore = useTradeAccountStore()
const accountId = ref(typeof route.query.accountId === 'string' ? route.query.accountId : 'SIM-QTEST-01')
const fromDate = ref(typeof route.query.fromDate === 'string' ? route.query.fromDate : dayjs().startOf('month').format('YYYY-MM-DD'))
const toDate = ref(typeof route.query.toDate === 'string' ? route.query.toDate : dayjs().format('YYYY-MM-DD'))
const state = useRequest(getHumanPostTrade)
const data = computed(() => state.data.value)
const summaryNarrative = computed(() => data.value?.summaryNarrative)
const detailVisible = ref(false)
const activeSection = ref<'performance' | 'attribution' | 'execution' | 'experience' | null>(null)
// Historical links/bookmarks must keep working after the approved account-ID corrections.
const legacyAccountIds: Record<string, string> = { 'SIM-QTEST-06': 'SIM-QTEST-03' }
const rangeError = computed(() => fromDate.value && toDate.value && dayjs(toDate.value).isBefore(dayjs(fromDate.value), 'day') ? '评价结束日不能早于开始日' : '')
const cards = computed(() => data.value ? [
  { key: 'performance' as const, data: data.value.performance, action: '看懂这段时间的表现' },
  { key: 'attribution' as const, data: data.value.attribution, action: '看钱从哪里来' },
  { key: 'execution' as const, data: data.value.execution, action: '看执行是否合格' },
] : [])
async function load(): Promise<void> {
  if (!accountId.value || !fromDate.value || !toDate.value || rangeError.value) return
  if (!accountStore.accounts.some((item) => item.accountId === accountId.value)) return
  await state.execute({ accountId: accountId.value, fromDate: fromDate.value, toDate: toDate.value })
}
function resolveAccountSelection(): void {
  const normalized = legacyAccountIds[accountId.value] || accountId.value
  const exists = (id: string) => accountStore.accounts.some((item) => item.accountId === id)
  if (exists(normalized)) accountId.value = normalized
  else if (!exists(accountId.value)) accountId.value = exists(accountStore.selectedAccountId) ? accountStore.selectedAccountId : (accountStore.accounts[0]?.accountId || '')
  if (accountId.value && accountStore.selectedAccountId !== accountId.value) accountStore.select(accountId.value)
}
function openDetail(section: 'performance' | 'attribution' | 'execution' | 'experience'): void {
  activeSection.value = section
  detailVisible.value = true
}
onMounted(async () => {
  // The store caches accounts across views; force a reload so renamed/new accounts are visible.
  await accountStore.load(true).catch(() => undefined)
  resolveAccountSelection()
  await load()
})
</script>

<template>
  <section data-testid="human-posttrade-workspace">
    <HumanEvaluationJourney active="post" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent="load">
        <el-form-item label="交易账户"><el-select v-model="accountId" filterable style="width: 230px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="account.name" :value="account.accountId" /></el-select></el-form-item>
        <el-form-item label="评价开始日"><el-date-picker v-model="fromDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 160px" /></el-form-item>
        <el-form-item label="评价结束日"><el-date-picker v-model="toDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 160px" /></el-form-item>
        <el-form-item><el-button native-type="submit" type="primary" :disabled="!accountId || !fromDate || !toDate || !!rangeError">生成阶段评价</el-button></el-form-item>
        <el-form-item><router-link :to="{ name: 'QuantFeedbackTechnical', query: { accountId, fromDate, asOfDate: toDate } }"><el-button>研究证据</el-button></router-link></el-form-item>
      </el-form>
    </el-card>
    <el-alert v-if="rangeError" :title="rangeError" type="warning" :closable="false" class="page-notice" data-testid="posttrade-range-error" />
    <DataState :loading="state.loading.value && !data" :error="state.error.value" :empty="!data && !state.loading.value" empty-text="请选择账户与评价区间" @retry="load">
      <template v-if="data">
        <section class="posttrade-hero">
          <div><span>事后评价 · 数据截至 {{ data.asOfDate }}</span><h2>{{ data.title }}</h2><p>{{ data.headline }}</p></div>
          <div class="posttrade-hero__range"><span>实际评价区间</span><strong>{{ data.fromDate }} 至 {{ data.toDate }}</strong></div>
        </section>
        <PostTradeNarrative :narrative="summaryNarrative" />
        <div class="posttrade-guide"><strong>先读四个答案，再决定是否深入证据</strong><span>每张卡只保留最关键的数字；完整指标、行业明细、执行方式、警告和来源都在独立抽屉里。</span></div>
        <div class="posttrade-grid">
          <article v-for="card in cards" :key="card.key" class="posttrade-card" :data-testid="`posttrade-${card.key}-card`">
            <span class="posttrade-card__stage">{{ card.key === 'performance' ? '收益与风险' : card.key === 'attribution' ? '收益来源' : '交易执行' }}</span>
            <h3>{{ card.data.title }}</h3>
            <p class="posttrade-card__headline">{{ card.data.headline }}</p>
            <div class="posttrade-card__metrics"><div v-for="metric in card.data.primaryMetrics" :key="metric.key"><span>{{ metric.label }}</span><strong>{{ metric.value }}</strong><small>{{ metric.sampleText || metric.description }}</small></div></div>
            <div class="posttrade-card__footer"><span>{{ card.data.warnings.length }} 条口径提醒</span><el-button type="primary" plain @click="openDetail(card.key)">{{ card.action }}</el-button></div>
          </article>
          <article class="posttrade-card posttrade-card--experience" data-testid="posttrade-experience-card">
            <span class="posttrade-card__stage">经验能否用于下一次</span>
            <div class="posttrade-card__title-row"><h3>{{ data.experience.title }}</h3><el-tag type="warning">{{ data.experience.statusText }}</el-tag></div>
            <p class="posttrade-card__headline">{{ data.experience.headline }}</p>
            <div class="posttrade-experience__answer"><strong>{{ data.experience.usableForDecision ? '已通过使用评审' : '不用于下一笔买入' }}</strong><span>{{ data.experience.usableForDecision ? '可查看使用规则与版本' : '样本覆盖和前瞻观察尚不足，不能把它包装成有效因子' }}</span></div>
            <ul><li v-for="item in data.experience.details" :key="item.label"><span>{{ item.label }}</span><strong>{{ item.statusText }}</strong></li></ul>
            <div class="posttrade-card__footer"><router-link :to="{ name: 'QuantDecisions', query: { type: 'BUY' } }">去事前简报核对</router-link><el-button type="primary" plain @click="openDetail('experience')">看经验证据</el-button></div>
          </article>
        </div>
      </template>
    </DataState>
    <PostTradeDetailDrawer v-model="detailVisible" :data="data" :section="activeSection" />
  </section>
</template>

<style scoped>
.posttrade-hero { display: flex; justify-content: space-between; align-items: flex-end; gap: 24px; margin-bottom: 18px; padding: 24px 26px; border-radius: 12px; color: #fff; background: linear-gradient(120deg, #14294e, #28518a); }
.posttrade-hero > div:first-child > span { color: #b6c9e8; font-size: 12px; }
.posttrade-hero h2 { margin: 7px 0 10px; font-size: 23px; }
.posttrade-hero p { max-width: 940px; margin: 0; color: #e1eaf8; font-size: 15px; line-height: 1.85; }
.posttrade-hero__range { flex-shrink: 0; padding: 12px 15px; border: 1px solid rgba(255,255,255,.18); border-radius: 8px; }
.posttrade-hero__range span { display: block; color: #b6c9e8; font-size: 11px; }
.posttrade-hero__range strong { display: block; margin-top: 6px; font-size: 13px; }
.posttrade-guide { display: flex; align-items: baseline; gap: 14px; margin: 20px 0 12px; }
.posttrade-guide strong { font-size: 16px; }
.posttrade-guide span { color: var(--app-muted); font-size: 12px; }
.posttrade-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.posttrade-card { display: flex; flex-direction: column; min-height: 385px; padding: 22px; border: 1px solid var(--app-border); border-radius: 12px; background: #fff; box-shadow: 0 5px 18px rgba(25,43,76,.035); }
.posttrade-card--experience { border-color: #ead8b6; background: linear-gradient(145deg, #fff, #fffcf5); }
.posttrade-card__stage { color: #7183a4; font-size: 11px; font-weight: 650; }
.posttrade-card h3 { margin: 8px 0 12px; font-size: 18px; }
.posttrade-card__title-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.posttrade-card__headline { min-height: 76px; margin: 0 0 16px; color: #52627a; font-size: 13px; line-height: 1.8; }
.posttrade-card__metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 9px; }
.posttrade-card__metrics > div { padding: 12px; border-radius: 8px; background: #f6f8fc; }
.posttrade-card__metrics span { display: block; min-height: 30px; color: var(--app-muted); font-size: 11px; }
.posttrade-card__metrics strong { display: block; margin-top: 5px; color: #1d3153; font-size: 20px; }
.posttrade-card__metrics small { display: block; margin-top: 6px; color: #8b96a8; font-size: 10px; line-height: 1.45; }
.posttrade-card__footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: auto; padding-top: 18px; }
.posttrade-card__footer > span, .posttrade-card__footer > a { color: var(--app-muted); font-size: 12px; }
.posttrade-experience__answer { display: flex; flex-direction: column; gap: 5px; padding: 13px 15px; border-radius: 8px; color: #805b20; background: #fff4df; }
.posttrade-experience__answer span { font-size: 12px; line-height: 1.55; }
.posttrade-card--experience ul { margin: 13px 0 0; padding: 0; list-style: none; }
.posttrade-card--experience li { display: flex; justify-content: space-between; padding: 6px 0; color: #6b6254; font-size: 12px; }
@media (max-width: 1100px) { .posttrade-grid { grid-template-columns: 1fr; } .posttrade-hero { align-items: flex-start; flex-direction: column; } }
@media (max-width: 600px) { .posttrade-card__metrics { grid-template-columns: 1fr; } .posttrade-guide { flex-direction: column; } }
</style>
