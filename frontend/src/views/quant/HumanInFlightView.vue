<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'

import { getHumanInFlightPage } from '@/api/human'
import type { HumanInFlightGroup } from '@/api/human'
import DataState from '@/components/common/DataState.vue'
import HumanEvaluationJourney from '@/components/human/HumanEvaluationJourney.vue'
import InFlightDetailDrawer from '@/components/human/InFlightDetailDrawer.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const route = useRoute()
const accountStore = useTradeAccountStore()
const accountId = ref(typeof route.query.accountId === 'string' ? route.query.accountId : 'SIM-QTEST-01')
const asOfDate = ref(typeof route.query.asOfDate === 'string' ? route.query.asOfDate : '')
const page = ref(1)
const pageSize = ref(10)
const detailVisible = ref(false)
const selectedParentId = ref('')
const selectedAsOfDate = ref('')
const state = useRequest(getHumanInFlightPage)
const data = computed(() => state.data.value)
const primaryWarning = computed(() => data.value?.warnings[0])

async function load(): Promise<void> {
  if (!accountId.value) return
  await state.execute({ accountId: accountId.value, asOfDate: asOfDate.value || undefined, page: page.value, size: pageSize.value })
}
function search(): void { page.value = 1; void load() }
function changePage(value: number): void { page.value = value; void load() }
function changeSize(value: number): void { pageSize.value = value; page.value = 1; void load() }
function parentId(group: HumanInFlightGroup): string {
  const value = group.technicalDetails.parentDecisionId
  if (typeof value === 'string') return value
  return group.detailRef.match(/in-flight\/([^?]+)/)?.[1] ?? ''
}
function openDetail(group: HumanInFlightGroup): void {
  selectedParentId.value = parentId(group)
  selectedAsOfDate.value = group.asOfDate
  detailVisible.value = true
}
function statusType(group: HumanInFlightGroup): 'warning' | 'success' | 'info' {
  if (group.summary.needActionCount > 0) return 'warning'
  if (group.summary.watchCount > 0) return 'info'
  return 'success'
}
onMounted(async () => {
  await accountStore.load().catch(() => undefined)
  if (!accountStore.accounts.some((item) => item.accountId === accountId.value)) accountId.value = accountStore.selectedAccountId || accountStore.accounts[0]?.accountId || ''
  if (typeof route.query.parentDecisionId === 'string') {
    selectedParentId.value = route.query.parentDecisionId
    selectedAsOfDate.value = asOfDate.value
    detailVisible.value = true
  }
  await load()
})
</script>

<template>
  <section data-testid="human-inflight-workspace">
    <HumanEvaluationJourney active="in" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent="search">
        <el-form-item label="交易账户"><el-select v-model="accountId" filterable style="width: 230px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="account.name" :value="account.accountId" /></el-select></el-form-item>
        <el-form-item label="处置交易日"><el-date-picker v-model="asOfDate" value-format="YYYY-MM-DD" clearable placeholder="最新有处置记录的交易日" style="width: 220px" /></el-form-item>
        <el-form-item><el-button native-type="submit" type="primary" :disabled="!accountId">查询处置</el-button></el-form-item>
      </el-form>
    </el-card>
    <DataState :loading="state.loading.value && !data" :error="state.error.value" :empty="!data && !state.loading.value" empty-text="请选择账户并查询持仓处置" @retry="load">
      <template v-if="data">
        <section class="inflight-headline">
          <div><span>事中评价 · {{ data.asOfDate }}</span><h2>{{ data.title }}</h2><p>{{ data.conclusionText }}</p></div>
          <el-tag type="info" effect="plain">开盘处置快照</el-tag>
        </section>
        <div class="inflight-summary">
          <div class="is-attention"><span>需要处理</span><strong>{{ data.summary.needActionCount }}</strong><small>优先打开对应处置组</small></div>
          <div><span>继续观察</span><strong>{{ data.summary.watchCount }}</strong><small>等待盘中或收盘检查</small></div>
          <div><span>已有结果</span><strong>{{ data.summary.doneCount }}</strong><small>成交、未成交或回放结果</small></div>
          <div><span>持有 / 可卖</span><strong>{{ data.summary.heldQty }} / {{ data.summary.availableQty }}</strong><small>股 · 按当日快照</small></div>
        </div>
        <el-alert v-if="primaryWarning" :title="primaryWarning.text" :description="primaryWarning.whatToDo" type="info" :closable="false" show-icon class="page-notice" />
        <div class="inflight-list-heading"><div><h3>按买入决策分组的处置事项</h3><span>每组只显示摘要，逐股理由与证据在详情抽屉中查看</span></div><span>共 {{ data.total }} 组</span></div>
        <div v-if="data.items.length" class="inflight-groups">
          <article v-for="group in data.items" :key="group.detailRef" class="inflight-group" :class="{ 'needs-action': group.summary.needActionCount > 0 }">
            <div class="inflight-group__main">
              <div class="inflight-group__title"><el-tag :type="statusType(group)">{{ group.statusText }}</el-tag><h3>{{ group.title }}</h3></div>
              <p>{{ group.conclusionText }}</p>
              <div class="inflight-group__counts"><span>持仓 <strong>{{ group.summary.itemCount }}</strong> 只</span><span>需要处理 <strong>{{ group.summary.needActionCount }}</strong></span><span>继续观察 <strong>{{ group.summary.watchCount }}</strong></span><span>已有结果 <strong>{{ group.summary.doneCount }}</strong></span><span>可卖 <strong>{{ group.summary.availableQty }}</strong> 股</span></div>
            </div>
            <el-button type="primary" plain @click="openDetail(group)">查看逐股处置</el-button>
          </article>
        </div>
        <el-empty v-else description="该交易日没有持仓处置记录；不会用当前持仓伪造历史快照" />
        <el-pagination v-if="data.total > 0" class="list-pagination" background :current-page="page" :page-size="pageSize" :page-sizes="[10, 20, 50, 100]" :total="data.total" layout="total, sizes, prev, pager, next, jumper" @current-change="changePage" @size-change="changeSize" />
        <el-collapse v-if="data.warnings.length > 1" class="inflight-warnings">
          <el-collapse-item :title="`查看全部 ${data.warnings.length} 条口径说明`" name="warnings"><div v-for="warning in data.warnings" :key="warning.text" class="inflight-warning"><strong>{{ warning.text }}</strong><p>{{ warning.whatToDo }}</p></div></el-collapse-item>
        </el-collapse>
      </template>
    </DataState>
    <InFlightDetailDrawer v-model="detailVisible" :parent-decision-id="selectedParentId" :account-id="accountId" :as-of-date="selectedAsOfDate || undefined" />
  </section>
</template>

<style scoped>
.inflight-headline { display: flex; justify-content: space-between; align-items: flex-start; gap: 18px; margin-bottom: 18px; padding: 22px 24px; border-radius: 12px; color: #fff; background: linear-gradient(120deg, #172b51, #274a83); }
.inflight-headline span { color: #b8c9e7; font-size: 12px; }
.inflight-headline h2 { margin: 7px 0 10px; font-size: 22px; }
.inflight-headline p { max-width: 960px; margin: 0; color: #e2eaf7; line-height: 1.8; }
.inflight-summary { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; margin-bottom: 18px; }
.inflight-summary > div { padding: 17px 19px; border: 1px solid var(--app-border); border-radius: 10px; background: #fff; }
.inflight-summary > div.is-attention { border-color: #eed3a1; background: #fffaf1; }
.inflight-summary span { color: var(--app-muted); font-size: 12px; }
.inflight-summary strong { display: block; margin-top: 7px; font-size: 24px; }
.inflight-summary small { display: block; margin-top: 6px; color: #8a96a9; }
.inflight-list-heading { display: flex; align-items: center; justify-content: space-between; margin: 22px 0 12px; }
.inflight-list-heading h3 { margin: 0 0 5px; font-size: 16px; }
.inflight-list-heading span { color: var(--app-muted); font-size: 12px; }
.inflight-groups { display: flex; flex-direction: column; gap: 12px; }
.inflight-group { display: flex; align-items: center; justify-content: space-between; gap: 20px; padding: 18px 20px; border: 1px solid var(--app-border); border-radius: 10px; background: #fff; }
.inflight-group.needs-action { border-left: 4px solid #d99a37; }
.inflight-group__main { min-width: 0; }
.inflight-group__title { display: flex; align-items: center; gap: 12px; }
.inflight-group__title h3 { margin: 0; font-size: 16px; }
.inflight-group__main > p { margin: 12px 0; color: #53627a; line-height: 1.75; }
.inflight-group__counts { display: flex; flex-wrap: wrap; gap: 8px 20px; color: var(--app-muted); font-size: 12px; }
.inflight-group__counts strong { color: #31425e; }
.list-pagination { justify-content: flex-end; margin-top: 18px; }
.inflight-warnings { margin-top: 20px; }
.inflight-warning { padding: 12px; }
.inflight-warning p { margin: 6px 0 0; color: var(--app-muted); }
@media (max-width: 1000px) { .inflight-summary { grid-template-columns: repeat(2, 1fr); } .inflight-group { align-items: flex-start; flex-direction: column; } }
</style>
