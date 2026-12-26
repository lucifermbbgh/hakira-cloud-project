<script setup lang="ts">
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getLatestNextTradingDay, getNextTradingDay } from '@/api/market'
import { getPortfolios } from '@/api/portfolio'
import { cancelTradeOrder, createTradeOrder, executeTradeOrders, getTradeOrderDetail, getTradeOrders, updateTradeOrder } from '@/api/trade'
import type { OrderCreatePayload, TradeExecutionResult as TradeExecutionResultData, TradeOrder, TradeOrderDetail } from '@/api/trade'
import { getCurrentIdentity } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import TradeExecutionResult from '@/components/trade/TradeExecutionResult.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'
import { formatDate } from '@/utils/formatDate'
import { formatDateTime } from '@/utils/formatDateTime'

const route = useRoute()
const router = useRouter()
const accountStore = useTradeAccountStore()
const requestState = useRequest(getTradeOrders)
const portfoliosState = useRequest(getPortfolios)
const result = computed(() => requestState.data.value)
const page = ref(1)
const size = ref(20)
const status = ref('')
const code = ref('')
const side = ref('')
const accountId = computed({ get: () => accountStore.selectedAccountId, set: (value: string) => accountStore.select(value) })
const permissions = ref<string[]>([])
const canOrder = computed(() => permissions.value.includes('TRADE_ORDER'))
const saving = ref(false)
const dialog = ref<'create' | 'edit' | 'execute' | ''>('')
const selectedOrder = ref<TradeOrder | null>(null)
const detailVisible = ref(false)
const detail = ref<TradeOrderDetail | null>(null)
const createForm = reactive<OrderCreatePayload>({ accountId: '', code: '510300', side: 'BUY', qty: 100, orderType: 'MARKET', price: 4, tif: 'DAY', executionPolicy: 'NEXT_OPEN', signalDate: '' })
const editForm = reactive({ price: undefined as number | undefined, qty: undefined as number | undefined })
const executeForm = reactive({ tradeDate: dayjs().format('YYYY-MM-DD'), participationRate: 0.1 })
const nextTradeDate = ref('')
const calendarLoading = ref(false)
const calendarError = ref('')
const executionResult = ref<TradeExecutionResultData | null>(null)
let calendarSequence = 0

const availablePortfolios = computed(() => (portfoliosState.data.value ?? []).filter((item) => item.accountId === createForm.accountId && item.status === 'ACTIVE'))
const portfolioError = computed(() => {
  if (portfoliosState.error.value) return portfoliosState.error.value
  if (!createForm.accountId) return '请选择账户'
  if (portfoliosState.data.value && !availablePortfolios.value.length) return '该账户暂无可用 ACTIVE 组合，不能创建 NEXT_OPEN 委托'
  return ''
})
const canSubmitCreate = computed(() => canOrder.value && !saving.value && !calendarLoading.value && !portfoliosState.loading.value
  && !portfolioError.value && !calendarError.value && !!createForm.accountId && !!createForm.code && Number(createForm.qty) > 0
  && !!createForm.signalDate && !!nextTradeDate.value && availablePortfolios.value.some((item) => item.portfolioId === createForm.portfolioId)
  && (createForm.orderType === 'MARKET' || Number(createForm.price) > 0))

async function load(): Promise<void> {
  await requestState.execute({ page: page.value, size: size.value, accountId: accountId.value || undefined, status: status.value || undefined, code: code.value || undefined, side: side.value || undefined })
}
function syncQuery(): void {
  void router.replace({ name: 'TradeOrders', query: { page: String(page.value), size: String(size.value), accountId: accountId.value || undefined, status: status.value || undefined, code: code.value || undefined, side: side.value || undefined } })
}
async function loadDefaultCalendar(): Promise<void> {
  const current = ++calendarSequence
  calendarLoading.value = true
  calendarError.value = ''
  nextTradeDate.value = ''
  try {
    const context = await getLatestNextTradingDay()
    if (current !== calendarSequence) return
    createForm.signalDate = context.signalDate
    nextTradeDate.value = context.nextTradeDate
  } catch (error) {
    if (current === calendarSequence) calendarError.value = getErrorMessage(error)
  } finally {
    if (current === calendarSequence) calendarLoading.value = false
  }
}
async function loadNextTradingDay(): Promise<void> {
  const current = ++calendarSequence
  calendarError.value = ''
  nextTradeDate.value = ''
  if (!createForm.signalDate) { calendarError.value = '请选择信号日'; return }
  calendarLoading.value = true
  try {
    const context = await getNextTradingDay(createForm.signalDate)
    if (current === calendarSequence) nextTradeDate.value = context.nextTradeDate
  } catch (error) {
    if (current === calendarSequence) calendarError.value = getErrorMessage(error)
  } finally {
    if (current === calendarSequence) calendarLoading.value = false
  }
}
async function openCreate(): Promise<void> {
  createForm.accountId = accountId.value || accountStore.accounts[0]?.accountId || ''
  createForm.executionPolicy = 'NEXT_OPEN'
  createForm.tif = 'DAY'
  createForm.signalDate = ''
  nextTradeDate.value = ''
  calendarError.value = ''
  dialog.value = 'create'
  await Promise.all([portfoliosState.execute(), loadDefaultCalendar()])
}
function openEdit(order: TradeOrder): void {
  selectedOrder.value = order
  editForm.price = order.price ? Number(order.price) : undefined
  editForm.qty = order.qty ? Number(order.qty) : undefined
  dialog.value = 'edit'
}
function openExecute(): void {
  executionResult.value = null
  dialog.value = 'execute'
}
async function submit(): Promise<void> {
  const action = dialog.value
  if (action === 'create' && !canSubmitCreate.value) {
    ElMessage.warning(calendarError.value || portfolioError.value || '请完整填写 NEXT_OPEN 委托字段')
    return
  }
  saving.value = true
  try {
    if (action === 'create') {
      const payload: OrderCreatePayload = { ...createForm, price: createForm.orderType === 'LIMIT' ? createForm.price : undefined }
      delete payload.tradeDate
      const created = await createTradeOrder(payload)
      ElMessage.success(`委托 ${created.orderId} 已创建，执行日 ${created.tradeDate}`)
      dialog.value = ''
    } else if (action === 'edit' && selectedOrder.value) {
      await updateTradeOrder(selectedOrder.value.orderId, { ...editForm })
      ElMessage.success('委托保存成功')
      dialog.value = ''
    } else if (action === 'execute') {
      executionResult.value = await executeTradeOrders({ ...executeForm, accountId: accountId.value || undefined })
      ElMessage.success('撮合执行完成')
    }
    await load()
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function cancel(order: TradeOrder): Promise<void> {
  try { await ElMessageBox.confirm(`撤销委托 ${order.orderId} 的剩余数量？`, '撤单确认', { type: 'warning' }) } catch { return }
  saving.value = true
  try { await cancelTradeOrder(order.orderId); ElMessage.success('撤单成功'); await load() } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function showDetail(order: TradeOrder): Promise<void> {
  try { detail.value = await getTradeOrderDetail(order.orderId); detailVisible.value = true } catch (error) { ElMessage.error(getErrorMessage(error)) }
}
watch(availablePortfolios, (options) => {
  if (!options.some((item) => item.portfolioId === createForm.portfolioId)) createForm.portfolioId = options.length === 1 ? options[0]?.portfolioId : ''
})
watch(() => createForm.accountId, () => { createForm.portfolioId = '' })
watch(() => route.query, (query) => {
  page.value = Math.max(1, Number(query.page) || 1)
  size.value = [10, 20, 50, 100].includes(Number(query.size)) ? Number(query.size) : 20
  status.value = typeof query.status === 'string' ? query.status : ''
  code.value = typeof query.code === 'string' ? query.code : ''
  side.value = typeof query.side === 'string' ? query.side : ''
  if (typeof query.accountId === 'string') accountStore.selectedAccountId = query.accountId
  void load()
}, { immediate: true })
onMounted(async () => {
  await accountStore.load()
  if (!route.query.accountId && accountStore.selectedAccountId) syncQuery()
  try { permissions.value = (await getCurrentIdentity()).permissions } catch { permissions.value = [] }
})
</script>

<template>
  <section>
    <PageHeader title="委托与执行管理" description="管理 NEXT_OPEN 与历史委托、成交余量、改单撤单和按日撮合；组合与 signalDate 在「新建委托」弹窗填写">
      <template #extra><el-button :disabled="!canOrder" @click="openExecute">按日撮合</el-button><el-button type="primary" :disabled="!canOrder" @click="openCreate">新建委托</el-button></template>
    </PageHeader>
    <el-alert v-if="!canOrder" title="当前用户没有 TRADE_ORDER 权限；如刚调整权限，请重新登录。" type="warning" show-icon :closable="false" class="page-notice" />
    <el-card class="panel-card filter-card" shadow="never"><el-form inline @submit.prevent="page = 1; syncQuery()">
      <el-form-item label="账户"><el-select v-model="accountId" clearable placeholder="全部账户" style="width: 190px"><el-option v-for="item in accountStore.accounts" :key="item.accountId" :label="item.name" :value="item.accountId" /></el-select></el-form-item>
      <el-form-item label="状态"><el-select v-model="status" clearable placeholder="全部" style="width: 165px"><el-option v-for="item in ['NEW','PARTIALLY_FILLED','FILLED','CANCELLED','REJECTED','EXPIRED']" :key="item" :label="item" :value="item" /></el-select></el-form-item>
      <el-form-item label="标的"><el-input v-model="code" clearable style="width: 125px" /></el-form-item><el-form-item label="方向"><el-select v-model="side" clearable style="width: 110px"><el-option label="买入" value="BUY" /><el-option label="卖出" value="SELL" /></el-select></el-form-item>
      <el-form-item><el-button type="primary" native-type="submit">查询</el-button></el-form-item>
    </el-form></el-card>
    <el-card class="panel-card" shadow="never" v-loading="saving"><DataState :loading="requestState.loading.value && !result" :error="requestState.error.value" :empty="!result?.items.length && !requestState.loading.value && !requestState.error.value" empty-text="暂无委托记录" @retry="load">
      <el-table :data="result?.items ?? []" border stripe row-key="orderId">
        <el-table-column label="委托 / 账户" min-width="220"><template #default="{ row }"><div class="subject-cell"><el-button link type="primary" class="entry-id" @click="showDetail(row)">{{ row.orderId }}</el-button><span>{{ row.accountId }} · {{ row.source }}</span></div></template></el-table-column>
        <el-table-column label="执行口径 / 信号日" min-width="160"><template #default="{ row }"><div class="subject-cell"><el-tag :type="row.executionPolicy === 'NEXT_OPEN' ? 'success' : 'info'" size="small">{{ row.executionPolicy || '历史兼容' }}</el-tag><span>{{ row.signalDate || '--' }}</span></div></template></el-table-column>
        <el-table-column label="执行日" width="112"><template #default="{ row }">{{ formatDate(row.tradeDate) }}</template></el-table-column>
        <el-table-column label="标的" min-width="145"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.code }}</strong><span>{{ row.name }}</span></div></template></el-table-column>
        <el-table-column label="方向" width="80" align="center"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
        <el-table-column label="委托价" width="90" align="right"><template #default="{ row }">{{ row.orderType === 'MARKET' ? '市价' : (row.price ?? '--') }}</template></el-table-column>
        <el-table-column label="委托/成交/剩余" min-width="160" align="right"><template #default="{ row }">{{ row.qty }} / {{ row.filledQty || 0 }} / {{ row.remainingQty ?? row.qty }}</template></el-table-column>
        <el-table-column label="成交均价" width="110" align="right"><template #default="{ row }">{{ row.avgFillPrice || '--' }}</template></el-table-column>
        <el-table-column label="成交金额" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.filledAmount" /></template></el-table-column>
        <el-table-column label="状态" width="160" align="center"><template #default="{ row }"><StatusTag :status="row.status" /><div v-if="row.rejectReason" class="text-muted table-action-note">{{ row.rejectReason }}</div></template></el-table-column>
        <el-table-column label="操作" width="130" fixed="right" align="center"><template #default="{ row }"><template v-if="['NEW','PARTIALLY_FILLED'].includes(row.status)"><el-button link type="primary" :disabled="!canOrder" @click="openEdit(row)">改单</el-button><el-button link type="danger" :disabled="!canOrder" @click="cancel(row)">撤单</el-button></template><span v-else>--</span></template></el-table-column>
      </el-table>
    </DataState><ServerPagination v-if="result" v-model:page="page" v-model:size="size" :total="result.total" :loading="requestState.loading.value" @change="syncQuery" /></el-card>

    <el-dialog :model-value="dialog === 'create'" title="新建委托" width="640px" @update:model-value="dialog = ''">
      <div v-loading="calendarLoading || portfoliosState.loading.value">
        <el-alert title="T 日收盘决策，下一交易日执行。常规委托仅使用 NEXT_OPEN + DAY；执行日由后端按交易日历最终确定。" type="info" :closable="false" class="page-notice" />
        <el-alert v-if="portfolioError" :title="portfolioError" type="warning" :closable="false" class="page-notice" />
        <el-alert v-if="calendarError" :title="calendarError" type="error" :closable="false" class="page-notice" />
        <el-form label-position="top"><div class="form-grid-2">
          <el-form-item label="账户" required><el-select v-model="createForm.accountId" style="width:100%"><el-option v-for="item in accountStore.accounts" :key="item.accountId" :label="item.name" :value="item.accountId" /></el-select></el-form-item>
          <el-form-item label="投资组合（归属账户）" required><el-select v-model="createForm.portfolioId" style="width:100%" placeholder="请选择 ACTIVE 组合"><el-option v-for="item in availablePortfolios" :key="item.portfolioId" :label="`${item.name}（${item.portfolioId}）`" :value="item.portfolioId" /></el-select></el-form-item>
          <el-form-item label="信号日（使用收盘后数据）" required><el-date-picker v-model="createForm.signalDate" value-format="YYYY-MM-DD" :clearable="false" style="width:100%" @change="loadNextTradingDay" /></el-form-item>
          <el-form-item label="下一交易日（真实日历）" required><el-input v-model="nextTradeDate" disabled placeholder="无可用交易日" /></el-form-item>
          <el-form-item label="执行口径"><el-select v-model="createForm.executionPolicy" disabled style="width:100%"><el-option label="NEXT_OPEN · 下一交易日开盘" value="NEXT_OPEN" /></el-select></el-form-item>
          <el-form-item label="有效期"><el-select v-model="createForm.tif" disabled style="width:100%"><el-option label="DAY · 仅执行日有效" value="DAY" /></el-select></el-form-item>
          <el-form-item label="标的代码" required><el-input v-model="createForm.code" /></el-form-item>
          <el-form-item label="方向"><el-radio-group v-model="createForm.side"><el-radio-button value="BUY">买入</el-radio-button><el-radio-button value="SELL">卖出</el-radio-button></el-radio-group></el-form-item>
          <el-form-item label="类型"><el-select v-model="createForm.orderType" style="width:100%"><el-option label="市价（开盘价正式样本）" value="MARKET" /><el-option label="限价（触价，单独分组）" value="LIMIT" /></el-select></el-form-item>
          <el-form-item label="数量（股）"><el-input-number v-model="createForm.qty" :min="100" :step="100" style="width:100%" /></el-form-item>
          <el-form-item v-if="createForm.orderType === 'LIMIT'" label="限价"><el-input-number v-model="createForm.price" :min="0.001" :precision="3" style="width:100%" /></el-form-item>
        </div></el-form>
      </div>
      <template #footer><el-button @click="dialog = ''">取消</el-button><el-button type="primary" :loading="saving" :disabled="!canSubmitCreate" @click="submit">提交委托</el-button></template>
    </el-dialog>

    <el-dialog :model-value="dialog === 'edit'" title="修改委托" width="440px" @update:model-value="dialog = ''">
      <el-alert title="仅 NEW / PARTIALLY_FILLED 可改；数量必须大于已成交数量且按手取整。改单会重新进行组合风控试算。" type="info" :closable="false" class="page-notice" />
      <el-descriptions v-if="selectedOrder" :column="1" border class="page-notice"><el-descriptions-item label="执行口径">{{ selectedOrder.executionPolicy || '历史兼容' }}</el-descriptions-item><el-descriptions-item label="信号日 / 执行日">{{ selectedOrder.signalDate || '--' }} / {{ selectedOrder.tradeDate }}</el-descriptions-item></el-descriptions>
      <el-form label-position="top"><el-form-item v-if="selectedOrder?.orderType === 'LIMIT'" label="新限价"><el-input-number v-model="editForm.price" :min="0.001" :precision="3" style="width:100%" /></el-form-item><el-form-item label="新委托数量"><el-input-number v-model="editForm.qty" :min="100" :step="100" style="width:100%" /></el-form-item></el-form>
      <template #footer><el-button @click="dialog = ''">取消</el-button><el-button type="primary" :loading="saving" @click="submit">保存改单</el-button></template>
    </el-dialog>

    <el-dialog :model-value="dialog === 'execute'" title="按日撮合" width="90%" @update:model-value="dialog = ''">
      <el-alert title="按成交量 × 参与率计算单日成交上限，同日已成交量会扣减额度。NEXT_OPEN 仅执行日可撮合，未成交及部分成交剩余当日末 EXPIRED；成交会生成真实凭证。" type="warning" :closable="false" class="page-notice" />
      <el-form inline @submit.prevent="submit"><el-form-item label="执行日期"><el-date-picker v-model="executeForm.tradeDate" value-format="YYYY-MM-DD" :clearable="false" /></el-form-item><el-form-item label="参与率（0~1）"><el-input-number v-model="executeForm.participationRate" :min="0.01" :max="1" :step="0.01" :precision="2" /></el-form-item></el-form>
      <TradeExecutionResult v-if="executionResult" :result="executionResult" />
      <template #footer><el-button @click="dialog = ''">{{ executionResult ? '关闭' : '取消' }}</el-button><el-button type="primary" :loading="saving" @click="submit">确认撮合</el-button></template>
    </el-dialog>

    <el-drawer v-model="detailVisible" title="委托详情与成交" size="65%">
      <template v-if="detail">
        <el-descriptions :column="3" border>
          <el-descriptions-item label="委托 ID" :span="2"><span class="entry-id">{{ detail.orderId }}</span></el-descriptions-item><el-descriptions-item label="状态"><StatusTag :status="detail.status" /></el-descriptions-item>
          <el-descriptions-item label="账户">{{ detail.accountId }}</el-descriptions-item><el-descriptions-item label="组合">{{ detail.portfolioId || '--' }}</el-descriptions-item><el-descriptions-item label="来源">{{ detail.source }} / {{ detail.strategy || '--' }}</el-descriptions-item>
          <el-descriptions-item label="执行口径">{{ detail.executionPolicy || '历史兼容' }}</el-descriptions-item><el-descriptions-item label="信号日">{{ detail.signalDate || '--' }}</el-descriptions-item><el-descriptions-item label="执行日">{{ detail.tradeDate }}</el-descriptions-item>
          <el-descriptions-item label="类型 / 有效期">{{ detail.orderType }} / {{ detail.tif }}</el-descriptions-item><el-descriptions-item label="委托价">{{ detail.orderType === 'MARKET' ? '市价' : (detail.price ?? '--') }}</el-descriptions-item><el-descriptions-item label="成交均价">{{ detail.avgFillPrice || '--' }}</el-descriptions-item>
          <el-descriptions-item label="拒绝/过期原因" :span="3">{{ detail.rejectReason || '--' }}</el-descriptions-item>
        </el-descriptions>
        <div class="coverage-toolbar"><strong>成交明细</strong><span class="text-muted">{{ detail.fills.length }} 笔</span></div>
        <el-table :data="detail.fills" border stripe row-key="fillId">
          <el-table-column prop="fillId" label="成交 ID" min-width="220" /><el-table-column label="成交时间" min-width="170"><template #default="{ row }">{{ formatDateTime(row.tradeTime) }}</template></el-table-column><el-table-column prop="price" label="成交价" width="100" align="right" /><el-table-column prop="qty" label="数量" width="100" align="right" /><el-table-column label="成交金额" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column><el-table-column prop="voucherNo" label="凭证号" min-width="150"><template #default="{ row }">{{ row.voucherNo || '--' }}</template></el-table-column>
        </el-table>
      </template>
    </el-drawer>
  </section>
</template>
