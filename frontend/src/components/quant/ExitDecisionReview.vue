<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'

import { confirmExitDecision, createExitDecision, getExitDecision, getExitDecisionPage, getQuantDecisions } from '@/api/quant'
import type { ExitDecision, ExitDecisionItem, QuantDecision } from '@/api/quant'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'
import { formatPercent } from '@/utils/formatPercent'

const props = defineProps<{ canManage: boolean; initialExitDecisionId?: string }>()
const accountId = ref('')
const status = ref('')
const date = ref('')
const page = ref(1)
const pageSize = ref(20)
const selectedId = ref('')
const detailVisible = ref(false)
const activeTab = ref('items')
const createVisible = ref(false)
const saving = ref(false)
const createForm = reactive({ parentDecisionId: '', tradeDate: '', note: '' })
const parentOptions = ref<QuantDecision[]>([])
const parentLoading = ref(false)
const requestState = useRequest(async () => getExitDecisionPage({ accountId: accountId.value || undefined, status: status.value || undefined, date: date.value || undefined, page: page.value, size: pageSize.value }))
const detailState = useRequest(getExitDecision)
const listData = computed(() => requestState.data.value)
const decisions = computed(() => listData.value?.items ?? [])
const detail = computed(() => detailState.data.value)
const policyText = computed(() => {
  const value = detail.value?.decision.policyJson
  if (!value) return '未提供'
  try { return JSON.stringify(JSON.parse(value), null, 2) } catch { return value }
})
function pct(value: number | null): string { return formatPercent(value) }
function actionLabel(action: string): string { return action === 'SELL' ? '卖出' : action === 'HOLD' ? '等待复核' : action || '未知' }
function exitReasonLabel(reason: string): string {
  const labels: Record<string, string> = { TAKE_PROFIT_NET: '费后止盈', STOP_LOSS: '止损', NO_TRIGGER_AT_OPEN: '09:30 未触发', TIME_EXIT: '时间退出', MANUAL: '人工决策' }
  return labels[reason] ?? reason ?? '未提供'
}
function detailText(item: ExitDecisionItem, key: string): string {
  const value = item.detail[key]
  return value === undefined || value === null || value === '' ? '--' : String(value)
}
function nextCheck(item: ExitDecisionItem): string {
  const value = detailText(item, 'nextCheck')
  return value === 'INTRADAY_STOP_TAKE_OR_TIME_EXIT' ? '盘中止损/止盈或时间退出复核' : value
}
async function selectDecision(row: ExitDecision): Promise<void> {
  selectedId.value = row.exitDecisionId
  detailVisible.value = true
  activeTab.value = 'items'
  await detailState.execute(row.exitDecisionId)
}
async function openDecisionById(exitDecisionId: string): Promise<void> {
  selectedId.value = exitDecisionId
  detailVisible.value = true
  activeTab.value = 'items'
  await detailState.execute(exitDecisionId)
}
async function load(): Promise<void> { await requestState.execute() }
function search(): void { page.value = 1; void load() }
function changePage(value: number): void { page.value = value; void load() }
function changeSize(value: number): void { pageSize.value = value; page.value = 1; void load() }
async function openCreate(): Promise<void> {
  createVisible.value = true
  parentLoading.value = true
  try {
    parentOptions.value = await getQuantDecisions({ status: 'CONFIRMED', limit: 100 })
    if (!createForm.parentDecisionId) createForm.parentDecisionId = parentOptions.value[0]?.decisionId ?? ''
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { parentLoading.value = false }
}
async function create(): Promise<void> {
  if (!createForm.parentDecisionId || !createForm.tradeDate) { ElMessage.warning('请选择父买入决策和卖出决策日期'); return }
  try { await ElMessageBox.confirm(`将按 ${createForm.tradeDate} 开盘价与实际买入成本创建 DRAFT 卖出决策，是否继续？`, '创建卖出决策', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    await createExitDecision({ ...createForm, note: createForm.note || undefined })
    ElMessage.success('卖出决策已创建')
    createVisible.value = false
    createForm.tradeDate = ''
    createForm.note = ''
    await load()
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function confirm(): Promise<void> {
  if (!selectedId.value) return
  try { await ElMessageBox.confirm('确认后该卖出决策将冻结，是否继续？', '确认卖出决策', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    await confirmExitDecision(selectedId.value)
    ElMessage.success('卖出决策已确认')
    await Promise.all([load(), detailState.execute(selectedId.value)])
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
watch(() => props.initialExitDecisionId, (id) => { if (id && id !== selectedId.value) void openDecisionById(id) }, { immediate: true })
onMounted(load)
</script>

<template>
  <section data-testid="exit-decision-review">
    <el-alert title="卖出决策的 DRAFT / CONFIRMED 是档案确认状态，不是委托成交状态，也不代表撤单。委托与成交必须以 execution 的实际关联、订单和成交记录为准；HOLD 仍只表示 09:30 未触发。" type="warning" :closable="false" class="page-notice" />
    <div class="coverage-toolbar"><span>卖出决策 / SELL</span><el-button type="primary" :disabled="!props.canManage" @click="openCreate">从父买入决策创建卖出决策</el-button></div>
    <el-card class="panel-card filter-card" shadow="never">
      <el-form inline @submit.prevent="search">
        <el-form-item label="账户"><el-input v-model="accountId" clearable style="width: 170px" /></el-form-item>
        <el-form-item label="状态"><el-select v-model="status" clearable style="width: 145px"><el-option v-for="item in ['DRAFT','CONFIRMED','CLOSED','CANCELLED']" :key="item" :label="item" :value="item" /></el-select></el-form-item>
        <el-form-item label="决策日期"><el-date-picker v-model="date" value-format="YYYY-MM-DD" style="width: 155px" /></el-form-item>
        <el-form-item><el-button native-type="submit" type="primary">查询</el-button></el-form-item>
      </el-form>
    </el-card>
    <DataState :loading="requestState.loading.value && !requestState.data.value" :error="requestState.error.value" :empty="!requestState.loading.value && decisions.length === 0" empty-text="当前条件没有卖出决策；这不是没有父买入决策" @retry="load">
      <el-card class="panel-card exit-list-card" shadow="never">
        <template #header><div class="panel-title"><span>卖出决策列表</span><small v-if="listData && !listData.limited">共 {{ listData.total }} 条 · 第 {{ page }} 页</small><small v-else>当前接口仅返回最近 {{ decisions.length }} 条 · 完整分页待契约</small></div></template>
        <el-table :data="decisions" border stripe highlight-current-row row-key="exitDecisionId" max-height="620" @row-click="selectDecision">
          <el-table-column prop="exitDecisionId" label="卖出决策 ID" min-width="225"><template #default="{ row }"><span class="entry-id">{{ row.exitDecisionId }}</span></template></el-table-column>
          <el-table-column prop="decisionDate" label="决策日" width="110" />
          <el-table-column label="父买入决策" min-width="225"><template #default="{ row }"><router-link :to="{ name: 'QuantDecisions', query: { type: 'BUY', decisionId: row.parentDecisionId } }" class="entry-id" @click.stop>{{ row.parentDecisionId }}</router-link></template></el-table-column>
          <el-table-column prop="accountId" label="账户" min-width="130" />
          <el-table-column prop="parentRuleId" label="父规则 / 版本" min-width="175"><template #default="{ row }">{{ row.parentRuleId }} / v{{ row.parentRuleVersion }}</template></el-table-column>
          <el-table-column label="决策确认状态" width="125"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column label="创建时间" min-width="165"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column>
          <el-table-column label="操作" width="160" fixed="right"><template #default="{ row }"><el-button link type="primary" @click.stop="selectDecision(row)">查看档案与执行</el-button></template></el-table-column>
        </el-table>
        <el-alert v-if="listData?.limited" title="后端当前仅支持限量列表；这里只展示真实返回值，不伪造总数或翻页。服务端 page/size/total 契约上线后自动启用分页。" type="info" :closable="false" class="list-limit-notice" />
        <el-pagination v-else-if="listData && listData.total !== null" class="list-pagination" background :current-page="page" :page-size="pageSize" :page-sizes="[10, 20, 50, 100]" :total="listData.total" layout="total, sizes, prev, pager, next, jumper" @current-change="changePage" @size-change="changeSize" />
      </el-card>
    </DataState>

    <el-drawer v-model="detailVisible" size="88%" direction="rtl" destroy-on-close :title="detail ? `卖出决策 ${detail.decision.exitDecisionId}` : '卖出决策档案'" data-testid="exit-decision-drawer">
      <DataState :loading="detailState.loading.value && !detail" :error="detailState.error.value" :empty="!detail && !detailState.loading.value" empty-text="请选择一条卖出决策" @retry="selectedId && detailState.execute(selectedId)">
        <el-card v-if="detail" class="panel-card reconcile-panel" shadow="never" data-testid="exit-decision-detail">
          <template #header><div class="panel-title"><span class="entry-id">{{ detail.decision.exitDecisionId }}</span><div><el-button v-if="detail.decision.status === 'DRAFT'" type="primary" :disabled="!props.canManage" :loading="saving" @click="confirm">确认卖出决策</el-button><StatusTag :status="detail.decision.status" /></div></div></template>
          <el-descriptions :column="3" border size="small">
            <el-descriptions-item label="类型 / 来源">{{ detail.decision.decisionType }} / {{ detail.decision.source }}</el-descriptions-item>
            <el-descriptions-item label="账户">{{ detail.decision.accountId }}</el-descriptions-item>
            <el-descriptions-item label="父规则">{{ detail.decision.parentRuleId }} / v{{ detail.decision.parentRuleVersion }}</el-descriptions-item>
            <el-descriptions-item label="决策日">{{ detail.decision.decisionDate }}</el-descriptions-item>
            <el-descriptions-item label="数据截止">{{ formatDateTime(detail.decision.dataCutoff) }}</el-descriptions-item>
            <el-descriptions-item label="确认信息">{{ detail.decision.confirmedBy || '--' }} · {{ formatDateTime(detail.decision.confirmedAt) }}</el-descriptions-item>
            <el-descriptions-item label="实际执行证据" :span="2">{{ detail.execution.linked ? '已关联父 BUY 执行' : '未关联' }} · 委托 {{ detail.execution.orders.length }} · 成交 {{ detail.execution.fills.length }}</el-descriptions-item>
            <el-descriptions-item label="说明" :span="3">{{ detail.decision.note || '--' }}</el-descriptions-item>
          </el-descriptions>
          <el-alert v-if="detail.parentDecision" title="父买入决策仍保留原始档案与对账关系；本页是独立退出决策视角。" type="info" :closable="false" class="page-notice reconcile-panel">
            <router-link :to="{ name: 'QuantDecisions', query: { type: 'BUY', decisionId: detail.parentDecision.decisionId } }">查看父买入决策 {{ detail.parentDecision.decisionId }}</router-link>
          </el-alert>

          <el-tabs v-model="activeTab" class="reconcile-panel">
            <el-tab-pane label="退出判断明细" name="items">
              <el-alert title="HOLD 只表示 09:30 未触发，等待盘中/收盘复核；不是最终持有结论。SELL 是决策动作，实际成交请继续核对委托与成交页签。" type="warning" :closable="false" class="page-notice" />
              <el-table :data="detail.items" border stripe row-key="code">
                <el-table-column label="股票" min-width="145"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.name }}</strong><span>{{ row.code }}</span></div></template></el-table-column>
                <el-table-column label="持有 / 可卖" width="110" align="right"><template #default="{ row }">{{ row.heldQty ?? '--' }} / {{ row.availableQty ?? '--' }}</template></el-table-column>
                <el-table-column label="实际成本均价" width="120" align="right"><template #default="{ row }"><MoneyText :value="row.avgCost" /></template></el-table-column>
                <el-table-column label="09:30 观测价" width="120" align="right"><template #default="{ row }"><MoneyText :value="row.observedPrice" /></template></el-table-column>
                <el-table-column label="净收益率" width="105" align="right"><template #default="{ row }">{{ pct(row.netReturn) }}</template></el-table-column>
                <el-table-column label="动作 / 原因" min-width="160"><template #default="{ row }"><el-tag :type="row.action === 'SELL' ? 'success' : 'warning'">{{ actionLabel(row.action) }}</el-tag><span class="exit-reason">{{ exitReasonLabel(row.exitReason) }}</span></template></el-table-column>
                <el-table-column label="判断说明" min-width="300"><template #default="{ row }">{{ detailText(row, 'explain') }}<div v-if="row.action === 'HOLD'" class="next-check">下一次：{{ nextCheck(row) }}</div></template></el-table-column>
                <el-table-column label="买入金额 / 费" width="135" align="right"><template #default="{ row }"><MoneyText :value="row.buyAmount" /> / <MoneyText :value="row.buyFees" /></template></el-table-column>
                <el-table-column label="卖出金额 / 费" width="135" align="right"><template #default="{ row }"><MoneyText :value="row.sellAmount" /> / <MoneyText :value="row.sellFees" /></template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane label="委托与成交" name="execution">
              <el-alert title="决策 CONFIRMED 只表示卖出判断已确认；是否成交由下面的实际委托与成交记录决定。执行单仍挂在父 BUY decisionId 下用于原闭环对账，本 SELL 档案不改变原关联。" type="info" :closable="false" class="page-notice" />
              <el-descriptions :column="3" border size="small" class="page-notice"><el-descriptions-item label="显式执行关联">{{ detail.execution.linked ? '已关联' : '未关联' }}</el-descriptions-item><el-descriptions-item label="委托数">{{ detail.execution.orders.length }}</el-descriptions-item><el-descriptions-item label="成交数">{{ detail.execution.fills.length }}</el-descriptions-item></el-descriptions>
              <h4>委托</h4>
              <el-table :data="detail.execution.orders" border stripe row-key="orderId">
                <el-table-column prop="orderId" label="委托 ID" min-width="220" />
                <el-table-column prop="code" label="代码" width="90" />
                <el-table-column prop="side" label="方向" width="80" />
                <el-table-column prop="qty" label="数量" width="85" align="right" />
                <el-table-column prop="filledQty" label="成交数量" width="95" align="right" />
                <el-table-column label="成交均价" width="100" align="right"><template #default="{ row }"><MoneyText :value="row.avgFillPrice" /></template></el-table-column>
                <el-table-column prop="filledAmount" label="成交金额" width="115" align="right"><template #default="{ row }"><MoneyText :value="row.filledAmount" /></template></el-table-column>
                <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
                <el-table-column prop="tradeDate" label="执行日" width="105" />
                <el-table-column prop="decisionId" label="父决策关联" min-width="210" />
              </el-table>
              <h4>成交</h4>
              <el-table :data="detail.execution.fills" border stripe row-key="fillId">
                <el-table-column prop="fillId" label="成交 ID" min-width="240" />
                <el-table-column prop="code" label="代码" width="90" />
                <el-table-column prop="side" label="方向" width="80" />
                <el-table-column prop="qty" label="数量" width="85" align="right" />
                <el-table-column label="价格" width="90" align="right"><template #default="{ row }"><MoneyText :value="row.price" /></template></el-table-column>
                <el-table-column prop="amount" label="金额" width="110" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column>
                <el-table-column label="佣金" width="85" align="right"><template #default="{ row }"><MoneyText :value="row.commission" /></template></el-table-column>
                <el-table-column label="印花税" width="85" align="right"><template #default="{ row }"><MoneyText :value="row.stampDuty" /></template></el-table-column>
                <el-table-column label="过户费" width="85" align="right"><template #default="{ row }"><MoneyText :value="row.transferFee" /></template></el-table-column>
                <el-table-column label="成交时间" min-width="160"><template #default="{ row }">{{ formatDateTime(row.tradeTime) }}</template></el-table-column>
              </el-table>
            </el-tab-pane>
            <el-tab-pane label="冻结退出策略" name="policy"><pre class="json-panel">{{ policyText }}</pre></el-tab-pane>
          </el-tabs>
        </el-card>
      </DataState>
    </el-drawer>

    <el-dialog v-model="createVisible" title="从父买入决策创建卖出决策" width="580px">
      <el-alert title="后端使用父 BUY 的未平持仓、实际成交成本与冻结 exitPolicy，按所选日期开盘价生成 DRAFT；同一父决策与日期幂等。不会自动确认或下单。" type="warning" :closable="false" class="page-notice" />
      <el-form label-position="top" @submit.prevent>
        <el-form-item label="父买入决策" required><el-select v-model="createForm.parentDecisionId" filterable :loading="parentLoading" style="width: 100%"><el-option v-for="item in parentOptions" :key="item.decisionId" :label="`${item.decisionId} · ${item.accountId} · ${item.decisionDate}`" :value="item.decisionId" /></el-select></el-form-item>
        <el-form-item label="卖出决策日期" required><el-date-picker v-model="createForm.tradeDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 100%" /></el-form-item>
        <el-form-item label="备注（可选）"><el-input v-model="createForm.note" type="textarea" :rows="3" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="createVisible = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="!createForm.parentDecisionId || !createForm.tradeDate" @click="create">创建 DRAFT</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.list-limit-notice { margin-top: 14px; }
.list-pagination { justify-content: flex-end; margin-top: 16px; }
.exit-reason { margin-left: 8px; color: #52617d; font-size: 12px; }
.next-check { margin-top: 5px; color: #8a6a27; font-size: 11px; }
h4 { margin: 18px 0 10px; font-size: 14px; }
</style>
