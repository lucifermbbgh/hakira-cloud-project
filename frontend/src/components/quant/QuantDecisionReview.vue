<script setup lang="ts">
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'

import { getHumanGlossary } from '@/api/human'
import { getNextTradingDay } from '@/api/market'
import { getDailyPnl } from '@/api/trade'
import { cancelQuantDecision, confirmQuantDecision, getQuantDecision, getQuantDecisionPage, getQuantDecisionStats, previewQuantDecision, reviewQuantDecision } from '@/api/quant'
import type { QuantDecision, QuantRule } from '@/api/quant'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import AccountRealizedPnlCard from '@/components/trade/AccountRealizedPnlCard.vue'
import DecisionBriefPanel from '@/components/human/DecisionBriefPanel.vue'
import HumanEvaluationJourney from '@/components/human/HumanEvaluationJourney.vue'
import DecisionEvidence360 from '@/components/quant/DecisionEvidence360.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'
import { glossaryLabel } from '@/utils/humanGlossary'
import { statusLabel } from '@/utils/statusMaps'

const props = withDefaults(defineProps<{ canManage: boolean; initialDecisionId?: string; rules?: QuantRule[] }>(), { rules: () => [] })
const accountStore = useTradeAccountStore()
const accountId = ref('')
const status = ref('')
const date = ref('')
const statsRange = ref<[string, string] | null>(null)
const page = ref(1)
const pageSize = ref(20)
const selectedId = ref('')
const detailVisible = ref(false)
const activeReport = ref('detail')
const previewDate = ref('')
const previewCalendarLoading = ref(false)
const previewCalendarError = ref('')
let previewCalendarSequence = 0
const saving = ref(false)
const reviewVisible = ref(false)
const reviewForm = reactive({ reviewDate: dayjs().format('YYYY-MM-DD'), exitReason: 'TIME_EXIT', followUp: 'NO_ACTION', followUpNote: '' })
const requestState = useRequest(async () => {
  const [decisionPage, stats, dailyPnl] = await Promise.all([
    getQuantDecisionPage({ accountId: accountId.value || undefined, date: date.value || undefined, status: status.value || undefined, page: page.value, size: pageSize.value }),
    getQuantDecisionStats({ accountId: accountId.value || undefined, from: statsRange.value?.[0], to: statsRange.value?.[1] }),
    getDailyPnl(statsRange.value?.[0], statsRange.value?.[1] ?? dayjs().format('YYYY-MM-DD'), accountId.value || undefined),
  ])
  return { decisions: decisionPage.items, decisionPage, stats, dailyPnl }
})
const detailState = useRequest(getQuantDecision)
const previewState = useRequest(previewQuantDecision)
const glossaryState = useRequest(getHumanGlossary)
const data = computed(() => requestState.data.value)
const detail = computed(() => detailState.data.value)
const preview = computed(() => previewState.data.value)
const reviewActionHint = computed(() => {
  if (!detail.value) return ''
  if (!props.canManage) return '需要 QUANT_MANAGE 权限才能生成复盘'
  if (detail.value.decision.status !== 'CONFIRMED') return '只有已确认决策可以生成复盘'
  const precheck = detail.value.reviewPrecheck
  if (!precheck) return '复盘前置状态未提供，不能生成复盘'
  if (!precheck.canReview) {
    const blocker = precheck.blockers.find((item) => item.code === precheck.primaryBlocker) ?? precheck.blockers[0]
    return blocker?.message || '当前决策未满足复盘条件'
  }
  return ''
})
function pct(value: number | null | undefined): string { return value === undefined || value === null ? '--' : formatPercent(value) }
function ruleName(ruleId: string): string {
  return props.rules.find((item) => item.ruleId === ruleId)?.ruleName ?? glossaryLabel(glossaryState.data.value, 'rules', ruleId)
}
function accountName(accountId: string): string {
  return accountStore.accounts.find((item) => item.accountId === accountId)?.name ?? '账户名称未提供'
}
async function loadPreviewTradingDay(row: QuantDecision): Promise<void> {
  const current = ++previewCalendarSequence
  previewCalendarLoading.value = true
  previewCalendarError.value = ''
  previewDate.value = ''
  try {
    const context = await getNextTradingDay(row.decisionDate)
    if (current === previewCalendarSequence) previewDate.value = context.nextTradeDate
  } catch (error) {
    if (current === previewCalendarSequence) previewCalendarError.value = getErrorMessage(error)
  } finally {
    if (current === previewCalendarSequence) previewCalendarLoading.value = false
  }
}
async function selectDecision(row: QuantDecision): Promise<void> {
  selectedId.value = row.decisionId
  detailVisible.value = true
  activeReport.value = 'detail'
  previewState.reset()
  await Promise.all([detailState.execute(row.decisionId), loadPreviewTradingDay(row)])
}
async function selectDecisionById(decisionId: string): Promise<void> {
  selectedId.value = decisionId
  detailVisible.value = true
  activeReport.value = 'detail'
  previewState.reset()
  const result = await detailState.execute(decisionId)
  if (result) await loadPreviewTradingDay(result.decision)
}
watch(() => props.initialDecisionId, (id) => { if (id) void selectDecisionById(id) }, { immediate: true })
async function load(): Promise<void> {
  const result = await requestState.execute()
  if (!result?.decisions.length) {
    if (props.initialDecisionId) await selectDecisionById(props.initialDecisionId)
    else { selectedId.value = ''; detailVisible.value = false; detailState.reset() }
    return
  }
  const selected = result.decisions.find((item) => item.decisionId === selectedId.value)
  if (selected && detailVisible.value) await selectDecision(selected)
  else if (!selected && props.initialDecisionId) await selectDecisionById(props.initialDecisionId)
  else if (!selected) { selectedId.value = ''; detailVisible.value = false; detailState.reset() }
}
function search(): void { page.value = 1; void load() }
function changePage(value: number): void { page.value = value; void load() }
function changeSize(value: number): void { pageSize.value = value; page.value = 1; void load() }
async function action(type: 'confirm' | 'cancel'): Promise<void> {
  if (!selectedId.value) return
  try { await ElMessageBox.confirm(type === 'confirm' ? '确认后决策将冻结，是否继续？' : '确认取消该 DRAFT 决策？', type === 'confirm' ? '确认决策' : '取消决策', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    if (type === 'confirm') await confirmQuantDecision(selectedId.value)
    else await cancelQuantDecision(selectedId.value)
    ElMessage.success(type === 'confirm' ? '决策已确认' : '决策已取消')
    await load()
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function review(): Promise<void> {
  saving.value = true
  try {
    await reviewQuantDecision(selectedId.value, { ...reviewForm })
    ElMessage.success('复盘已生成')
    reviewVisible.value = false
    activeReport.value = 'review'
    await load()
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
function loadPreview(): void {
  if (!selectedId.value || !previewDate.value || previewCalendarLoading.value || previewCalendarError.value) return
  void previewState.execute(selectedId.value, previewDate.value)
}
onMounted(() => {
  void accountStore.load()
  void glossaryState.execute()
  void load()
})
</script>

<template>
  <HumanEvaluationJourney active="pre" />
  <el-alert title="先读中文简报，再按需查看候选、处置、复盘或技术证据。执行证据只使用决策与委托的显式关联；历史策略字段仅作线索。本页不自动下单。" type="info" :closable="false" class="page-notice" />
  <div class="coverage-toolbar"><span>创建买入草案需要明确的规则运行来源；请先在运行结果看板选择一个已完成批次。</span><router-link :to="{ name: 'QuantRuns' }"><el-button>去选择规则运行</el-button></router-link></div>
  <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value" @retry="load">
    <template v-if="data">
      <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="search"><el-form-item label="账户"><el-select v-model="accountId" filterable clearable placeholder="全部账户" style="width: 200px"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="account.name" :value="account.accountId" /></el-select></el-form-item><el-form-item label="状态"><el-select v-model="status" clearable placeholder="全部状态" style="width: 140px"><el-option v-for="item in ['DRAFT','CONFIRMED','CLOSED','CANCELLED']" :key="item" :label="statusLabel(item)" :value="item" /></el-select></el-form-item><el-form-item label="决策日期"><el-date-picker v-model="date" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item><el-form-item label="统计区间"><el-date-picker v-model="statsRange" type="daterange" value-format="YYYY-MM-DD" style="width: 250px" /></el-form-item><el-form-item><el-button native-type="submit" type="primary">查询</el-button><el-button @click="statsRange = null; search()">截至今日</el-button></el-form-item></el-form></el-card>
      <AccountRealizedPnlCard :account-id="accountId" :rows="data.dailyPnl" :from-date="statsRange?.[0]" :to-date="statsRange?.[1] ?? dayjs().format('YYYY-MM-DD')" :loading="requestState.loading.value" :error="requestState.error.value" @retry="load" />
      <section class="decision-review-stats" data-testid="review-sample-stats">
        <div class="decision-section-heading"><strong>复盘样本统计</strong><span>胜率、净盈亏、费用、收益率和回撤仅统计已生成复盘的样本；决策总数包含未复盘。</span></div>
        <div class="metric-grid decision-stats-grid">
          <div class="metric-card"><div class="metric-card__label">决策总数 / 其中已复盘</div><div class="metric-card__value">{{ data.stats.decisions }} / {{ data.stats.reviewed }}</div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本胜率</div><div class="metric-card__value">{{ pct(data.stats.winRate) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本累计净盈亏</div><div class="metric-card__value"><MoneyText :value="data.stats.cumulativeNetPnl" signed /></div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本累计费用</div><div class="metric-card__value"><MoneyText :value="data.stats.cumulativeFees" /></div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本平均净收益</div><div class="metric-card__value">{{ pct(data.stats.avgNetReturn) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本平均超额收益</div><div class="metric-card__value">{{ pct(data.stats.avgExcessReturn) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本盈亏比</div><div class="metric-card__value">{{ data.stats.profitFactor?.toFixed(2) ?? '--' }}</div></div>
          <div class="metric-card"><div class="metric-card__label">复盘样本最大回撤</div><div class="metric-card__value">{{ pct(data.stats.maxDrawdownPct) }}</div></div>
        </div>
      </section>
      <el-card class="panel-card decision-list-card" shadow="never" v-loading="saving">
        <template #header><div class="panel-title"><span>买入决策列表</span><small>共 {{ data.decisionPage.total }} 条 · 第 {{ data.decisionPage.page }} / {{ data.decisionPage.totalPages }} 页</small></div></template>
        <el-table :data="data.decisions" border stripe highlight-current-row row-key="decisionId" max-height="620" @row-click="selectDecision">
          <el-table-column prop="decisionDate" label="决策日" width="120" />
          <el-table-column label="选股规则" min-width="210"><template #default="{ row }">{{ ruleName(row.ruleId) }}</template></el-table-column>
          <el-table-column label="交易账户" min-width="160"><template #default="{ row }">{{ accountName(row.accountId) }}</template></el-table-column>
          <el-table-column label="预算" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.totalBudget" /></template></el-table-column>
          <el-table-column label="决策确认状态" width="125"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column label="创建时间" min-width="165"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column>
          <el-table-column label="操作" width="135" fixed="right"><template #default="{ row }"><el-button link type="primary" :data-decision-id="row.decisionId" @click.stop="selectDecision(row)">查看事前简报</el-button></template></el-table-column>
        </el-table>
        <el-pagination class="list-pagination" background :current-page="page" :page-size="pageSize" :page-sizes="[10, 20, 50, 100]" :total="data.decisionPage.total" layout="total, sizes, prev, pager, next, jumper" @current-change="changePage" @size-change="changeSize" />
      </el-card>
    </template>
  </DataState>

  <el-drawer v-model="detailVisible" size="88%" direction="rtl" destroy-on-close :title="detail ? `${detail.decision.decisionDate} · 买入决策简报` : '买入决策档案'" data-testid="buy-decision-drawer">
    <DataState :loading="detailState.loading.value && !detail" :error="detailState.error.value" :empty="!detail && !detailState.loading.value" empty-text="请选择一条决策查看报告" @retry="load">
      <el-card v-if="detail" class="panel-card reconcile-panel decision-detail-card" shadow="never"><template #header><div class="panel-title"><span>决策操作与状态</span><div><el-button v-if="detail.decision.status === 'DRAFT'" :disabled="!props.canManage" @click="action('confirm')">确认</el-button><el-button v-if="detail.decision.status === 'DRAFT'" type="danger" :disabled="!props.canManage" @click="action('cancel')">取消决策</el-button><StatusTag :status="detail.decision.status" /></div></div></template>
        <DecisionBriefPanel :decision-id="detail.decision.decisionId" :items="detail.items" />
        <el-tabs v-model="activeReport" class="decision-report-tabs">
          <el-tab-pane label="技术证据" name="evidence">
            <el-descriptions :column="3" border><el-descriptions-item label="规则">{{ detail.decision.ruleId }} / v{{ detail.decision.ruleVersion }}</el-descriptions-item><el-descriptions-item label="账户">{{ detail.decision.accountId }}</el-descriptions-item><el-descriptions-item label="预算"><MoneyText :value="detail.decision.totalBudget" /></el-descriptions-item><el-descriptions-item label="数据截止">{{ formatDateTime(detail.decision.dataCutoff) }}</el-descriptions-item><el-descriptions-item label="退出策略" :span="2"><span class="entry-id">{{ JSON.stringify(detail.decision.exitPolicy) }}</span></el-descriptions-item><el-descriptions-item label="备注" :span="3">{{ detail.decision.note || '--' }}</el-descriptions-item></el-descriptions>
            <DecisionEvidence360 v-if="activeReport === 'evidence'" :decision-id="detail.decision.decisionId" />
          </el-tab-pane>
          <el-tab-pane label="候选与买入计划" name="detail"><el-table :data="detail.items" border stripe row-key="code"><el-table-column prop="rankNo" label="排名" width="70" /><el-table-column prop="name" label="股票名称" min-width="130" /><el-table-column label="分数" width="90" align="right"><template #default="{ row }">{{ row.score?.toFixed(2) ?? '--' }}</template></el-table-column><el-table-column label="目标权重" width="110" align="right"><template #default="{ row }">{{ pct(row.targetWeight) }}</template></el-table-column><el-table-column prop="plannedQty" label="计划数量" width="110" align="right" /><el-table-column prop="referencePrice" label="参考价" width="110" align="right" /><el-table-column label="预估金额" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.estimatedAmount" /></template></el-table-column><el-table-column label="进入候选名单" width="120"><template #default="{ row }">{{ row.triggered ? '是' : '否' }}</template></el-table-column></el-table></el-tab-pane>
          <el-tab-pane label="事中持仓处置" name="inFlight">
            <el-result icon="info" title="买入之后，持仓每天怎么处理" sub-title="前往独立事中工作区，按交易日查看逐股处置原因、成交结果和复盘；开盘快照不代表收盘最终持仓。">
              <template #extra><router-link :to="{ name: 'QuantInFlight', query: { parentDecisionId: detail.decision.decisionId, accountId: detail.decision.accountId, asOfDate: previewDate || undefined } }"><el-button type="primary">打开持仓处置</el-button></router-link></template>
            </el-result>
          </el-tab-pane>
          <el-tab-pane label="下一交易日情景" name="preview"><el-alert v-if="previewCalendarError" :title="previewCalendarError" type="error" :closable="false" class="page-notice"><el-button link type="primary" :disabled="!detail" @click="detail && loadPreviewTradingDay(detail.decision)">重试日历</el-button></el-alert><el-form inline @submit.prevent="loadPreview"><el-form-item label="预览交易日"><el-date-picker v-model="previewDate" value-format="YYYY-MM-DD" :clearable="false" :disabled="previewCalendarLoading" /></el-form-item><el-form-item><el-button native-type="submit" type="primary" :loading="previewCalendarLoading" :disabled="!previewDate || previewCalendarLoading || !!previewCalendarError">生成只读预览</el-button></el-form-item></el-form><DataState :loading="previewState.loading.value" :error="previewState.error.value" :empty="!preview && !previewState.loading.value" empty-text="选择交易日生成 T+1 假设费后预览"><template v-if="preview"><el-descriptions :column="3" border class="page-notice"><el-descriptions-item label="开盘缺口">{{ pct(preview.summary.openGapPct) }}</el-descriptions-item><el-descriptions-item label="开盘假设费后收益">{{ pct(preview.summary.avgHypoNetReturnOpen) }}</el-descriptions-item><el-descriptions-item label="收盘假设费后收益">{{ pct(preview.summary.avgHypoNetReturnClose) }}</el-descriptions-item><el-descriptions-item label="开盘止损">{{ preview.summary.openStopCount }}</el-descriptions-item><el-descriptions-item label="盘中止损">{{ preview.summary.intradayStopCount }}</el-descriptions-item><el-descriptions-item label="止盈">{{ preview.summary.takeProfitCount }}</el-descriptions-item></el-descriptions><el-alert :title="preview.feeModel" type="info" :closable="false" class="page-notice" /><el-table :data="preview.items" border stripe row-key="code"><el-table-column prop="name" label="股票名称" min-width="130" /><el-table-column prop="plannedQty" label="数量" width="90" align="right" /><el-table-column label="开盘缺口" width="110" align="right"><template #default="{ row }">{{ pct(row.openGapPct) }}</template></el-table-column><el-table-column label="开盘费后收益" min-width="130" align="right"><template #default="{ row }">{{ pct(row.hypoNetReturnOpen) }}</template></el-table-column><el-table-column label="收盘费后收益" min-width="130" align="right"><template #default="{ row }">{{ pct(row.hypoNetReturnClose) }}</template></el-table-column><el-table-column label="止损/止盈标记" min-width="190"><template #default="{ row }"><el-tag v-if="row.openStopTriggered" type="danger">开盘止损</el-tag><el-tag v-if="row.intradayStopTouched" type="danger">盘中止损</el-tag><el-tag v-if="row.takeProfitTouched" type="success">止盈</el-tag><span v-if="!row.openStopTriggered && !row.intradayStopTouched && !row.takeProfitTouched">--</span></template></el-table-column></el-table></template></DataState></el-tab-pane>
          <el-tab-pane label="结果复盘" name="review"><el-empty v-if="!detail.review" description="尚未生成复盘"><el-button :disabled="!!reviewActionHint" type="primary" @click="reviewVisible = true">生成复盘</el-button><p v-if="reviewActionHint" class="review-action-hint" data-testid="review-action-hint">{{ reviewActionHint }}</p></el-empty><template v-else><el-descriptions :column="4" border><el-descriptions-item label="买入金额"><MoneyText :value="detail.review.buyAmount" /></el-descriptions-item><el-descriptions-item label="卖出金额"><MoneyText :value="detail.review.sellAmount" /></el-descriptions-item><el-descriptions-item label="费用"><MoneyText :value="detail.review.fees" /></el-descriptions-item><el-descriptions-item label="毛盈亏"><MoneyText :value="detail.review.grossPnl" signed /></el-descriptions-item><el-descriptions-item label="净盈亏"><MoneyText :value="detail.review.netPnl" signed /></el-descriptions-item><el-descriptions-item label="净收益">{{ pct(detail.review.netReturn) }}</el-descriptions-item><el-descriptions-item label="基准收益">{{ pct(detail.review.benchmarkReturn) }}</el-descriptions-item><el-descriptions-item label="超额收益">{{ pct(detail.review.excessReturn) }}</el-descriptions-item><el-descriptions-item label="持有期最大不利波动">{{ pct(detail.review.mae) }}</el-descriptions-item><el-descriptions-item label="持有期最大有利波动">{{ pct(detail.review.mfe) }}</el-descriptions-item><el-descriptions-item label="开盘缺口">{{ pct(detail.review.openGapPct) }}</el-descriptions-item><el-descriptions-item label="是否盈利"><el-tag :type="detail.review.win ? 'success' : 'danger'">{{ detail.review.win ? '是' : '否' }}</el-tag></el-descriptions-item><el-descriptions-item label="退出原因">{{ glossaryLabel(glossaryState.data.value, 'exitReasons', detail.review.exitReason) }}</el-descriptions-item><el-descriptions-item label="复盘日">{{ detail.review.reviewDate }}</el-descriptions-item><el-descriptions-item label="说明" :span="4">{{ detail.review.followUpNote || '--' }}</el-descriptions-item></el-descriptions><div class="coverage-toolbar"><strong>逐股明细</strong><span class="text-muted">委托 {{ detail.review.orderCount }} · 成交 {{ detail.review.fillCount }}</span></div><el-table :data="detail.review.items" border stripe row-key="code"><el-table-column prop="name" label="股票名称" min-width="130" /><el-table-column label="买/卖数量" width="110" align="right"><template #default="{ row }">{{ row.buyQty }} / {{ row.sellQty }}</template></el-table-column><el-table-column label="买/卖均价" width="130" align="right"><template #default="{ row }">{{ row.buyAvgPrice }} / {{ row.sellAvgPrice }}</template></el-table-column><el-table-column label="净盈亏" min-width="110" align="right"><template #default="{ row }"><MoneyText :value="row.netPnl" signed /></template></el-table-column><el-table-column label="净收益" width="100" align="right"><template #default="{ row }">{{ pct(row.netReturn) }}</template></el-table-column><el-table-column label="最大不利 / 有利波动" min-width="170" align="right"><template #default="{ row }">{{ pct(row.mae) }} / {{ pct(row.mfe) }}</template></el-table-column><el-table-column label="开盘缺口" width="110" align="right"><template #default="{ row }">{{ pct(row.openGapPct) }}</template></el-table-column></el-table></template></el-tab-pane>
        </el-tabs>
      </el-card>
    </DataState>
  </el-drawer>

  <el-dialog v-model="reviewVisible" title="生成复盘" width="500px"><el-alert title="复盘只汇总显式关联到该决策的委托/成交；BUY/SELL 总股数必须相等，提交后决策关闭。" type="warning" :closable="false" class="page-notice" /><el-form label-position="top"><el-form-item label="复盘日期"><el-date-picker v-model="reviewForm.reviewDate" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item><el-form-item label="退出原因"><el-select v-model="reviewForm.exitReason" style="width:100%"><el-option v-for="item in ['TAKE_PROFIT_NET','STOP_LOSS','TIME_EXIT','MANUAL']" :key="item" :label="item" :value="item" /></el-select></el-form-item><el-form-item label="后续观点"><el-select v-model="reviewForm.followUp" style="width:100%"><el-option v-for="item in ['BULLISH','HOLD','BEARISH','NO_ACTION']" :key="item" :label="item" :value="item" /></el-select></el-form-item><el-form-item label="备注"><el-input v-model="reviewForm.followUpNote" type="textarea" /></el-form-item></el-form><template #footer><el-button @click="reviewVisible = false">取消</el-button><el-button type="primary" :loading="saving" @click="review">提交复盘</el-button></template></el-dialog>
</template>

<style scoped>
.decision-review-stats { margin-bottom: 18px; }
.decision-section-heading { display: flex; flex-wrap: wrap; align-items: baseline; justify-content: space-between; gap: 8px 20px; margin-bottom: 12px; }
.decision-section-heading strong { color: #16233c; font-size: 16px; }
.decision-section-heading span { color: var(--app-muted); font-size: 12px; }
.list-limit-notice { margin-top: 14px; }
.list-pagination { justify-content: flex-end; margin-top: 16px; }
.review-action-hint { max-width: 520px; margin: 12px auto 0; color: #8a6a27; font-size: 12px; line-height: 1.6; }
</style>
