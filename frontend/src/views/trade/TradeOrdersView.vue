<script setup lang="ts">
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { cancelTradeOrder, createTradeOrder, executeTradeOrders, getTradeOrderDetail, getTradeOrders, updateTradeOrder } from '@/api/trade'
import type { OrderCreatePayload, TradeOrder } from '@/api/trade'
import { getCurrentIdentity } from '@/api/system'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { useTradeAccountStore } from '@/stores/tradeAccount'
import { formatDate } from '@/utils/formatDate'

const route = useRoute()
const router = useRouter()
const accountStore = useTradeAccountStore()
const requestState = useRequest(getTradeOrders)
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
const detail = ref<Record<string, unknown>>({})
const createForm = reactive<OrderCreatePayload>({ accountId: '', code: '510300', side: 'BUY', qty: 100, orderType: 'LIMIT', price: 4, tif: 'GTC', tradeDate: dayjs().format('YYYY-MM-DD') })
const editForm = reactive({ price: undefined as number | undefined, qty: undefined as number | undefined })
const executeForm = reactive({ tradeDate: dayjs().format('YYYY-MM-DD'), participationRate: 0.1 })

async function load(): Promise<void> {
  await requestState.execute({ page: page.value, size: size.value, accountId: accountId.value || undefined, status: status.value || undefined, code: code.value || undefined, side: side.value || undefined })
}
function syncQuery(): void {
  void router.replace({ name: 'TradeOrders', query: { page: String(page.value), size: String(size.value), accountId: accountId.value || undefined, status: status.value || undefined, code: code.value || undefined, side: side.value || undefined } })
}
function openCreate(): void {
  createForm.accountId = accountId.value || accountStore.accounts[0]?.accountId || ''
  dialog.value = 'create'
}
function openEdit(order: TradeOrder): void {
  selectedOrder.value = order
  editForm.price = order.price ? Number(order.price) : undefined
  editForm.qty = order.qty ? Number(order.qty) : undefined
  dialog.value = 'edit'
}
async function submit(): Promise<void> {
  saving.value = true
  try {
    if (dialog.value === 'create') await createTradeOrder({ ...createForm, price: createForm.orderType === 'LIMIT' ? createForm.price : undefined })
    else if (dialog.value === 'edit' && selectedOrder.value) await updateTradeOrder(selectedOrder.value.orderId, { ...editForm })
    else if (dialog.value === 'execute') await executeTradeOrders({ ...executeForm, accountId: accountId.value || undefined })
    ElMessage.success(dialog.value === 'execute' ? '撮合执行成功' : '委托保存成功')
    dialog.value = ''
    await load()
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function cancel(order: TradeOrder): Promise<void> {
  try { await ElMessageBox.confirm(`撤销委托 ${order.orderId} 的剩余数量？`, '撤单确认', { type: 'warning' }) } catch { return }
  saving.value = true
  try { await cancelTradeOrder(order.orderId); ElMessage.success('撤单成功'); await load() } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function showDetail(order: TradeOrder): Promise<void> {
  try { detail.value = await getTradeOrderDetail(order.orderId) as Record<string, unknown>; detailVisible.value = true } catch (error) { ElMessage.error(getErrorMessage(error)) }
}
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
    <PageHeader title="委托与执行管理" description="管理 NEW/PARTIALLY_FILLED 委托、成交余量、改单撤单和按日撮合">
      <template #extra><el-button :disabled="!canOrder" @click="dialog = 'execute'">按日撮合</el-button><el-button type="primary" :disabled="!canOrder" @click="openCreate">新建委托</el-button></template>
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
        <el-table-column label="日期" width="112"><template #default="{ row }">{{ formatDate(row.tradeDate) }}</template></el-table-column>
        <el-table-column label="标的" min-width="145"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.code }}</strong><span>{{ row.name }}</span></div></template></el-table-column>
        <el-table-column label="方向" width="80" align="center"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
        <el-table-column label="价格" width="90" align="right"><template #default="{ row }">{{ row.price || '市价' }}</template></el-table-column>
        <el-table-column label="委托/成交/剩余" min-width="160" align="right"><template #default="{ row }">{{ row.qty }} / {{ row.filledQty || 0 }} / {{ row.remainingQty ?? row.qty }}</template></el-table-column>
        <el-table-column label="成交均价" width="110" align="right"><template #default="{ row }">{{ row.avgFillPrice || '--' }}</template></el-table-column>
        <el-table-column label="成交金额" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.filledAmount" /></template></el-table-column>
        <el-table-column label="状态" width="160" align="center"><template #default="{ row }"><StatusTag :status="row.status" /><div v-if="row.rejectReason" class="text-muted table-action-note">{{ row.rejectReason }}</div></template></el-table-column>
        <el-table-column label="操作" width="130" fixed="right" align="center"><template #default="{ row }"><template v-if="['NEW','PARTIALLY_FILLED'].includes(row.status)"><el-button link type="primary" :disabled="!canOrder" @click="openEdit(row)">改单</el-button><el-button link type="danger" :disabled="!canOrder" @click="cancel(row)">撤单</el-button></template><span v-else>--</span></template></el-table-column>
      </el-table>
    </DataState><ServerPagination v-if="result" v-model:page="page" v-model:size="size" :total="result.total" :loading="requestState.loading.value" @change="syncQuery" /></el-card>

    <el-dialog :model-value="dialog === 'create'" title="新建委托" width="520px" @update:model-value="dialog = ''"><el-form label-position="top"><div class="form-grid-2"><el-form-item label="账户" required><el-select v-model="createForm.accountId" style="width:100%"><el-option v-for="item in accountStore.accounts" :key="item.accountId" :label="item.name" :value="item.accountId" /></el-select></el-form-item><el-form-item label="标的代码" required><el-input v-model="createForm.code" /></el-form-item><el-form-item label="方向"><el-radio-group v-model="createForm.side"><el-radio-button value="BUY">买入</el-radio-button><el-radio-button value="SELL">卖出</el-radio-button></el-radio-group></el-form-item><el-form-item label="交易日期"><el-date-picker v-model="createForm.tradeDate" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item><el-form-item label="类型"><el-select v-model="createForm.orderType" style="width:100%"><el-option label="限价" value="LIMIT" /><el-option label="市价" value="MARKET" /></el-select></el-form-item><el-form-item label="有效期"><el-select v-model="createForm.tif" style="width:100%"><el-option label="GTC" value="GTC" /><el-option label="DAY" value="DAY" /></el-select></el-form-item><el-form-item label="数量（股）"><el-input-number v-model="createForm.qty" :min="100" :step="100" style="width:100%" /></el-form-item><el-form-item v-if="createForm.orderType === 'LIMIT'" label="限价"><el-input-number v-model="createForm.price" :min="0.001" :precision="3" style="width:100%" /></el-form-item></div></el-form><template #footer><el-button @click="dialog = ''">取消</el-button><el-button type="primary" :loading="saving" @click="submit">提交委托</el-button></template></el-dialog>
    <el-dialog :model-value="dialog === 'edit'" title="修改委托" width="440px" @update:model-value="dialog = ''"><el-alert title="仅 NEW / PARTIALLY_FILLED 可改；数量必须大于已成交数量且按手取整。" type="info" :closable="false" class="page-notice" /><el-form label-position="top"><el-form-item v-if="selectedOrder?.orderType === 'LIMIT'" label="新限价"><el-input-number v-model="editForm.price" :min="0.001" :precision="3" style="width:100%" /></el-form-item><el-form-item label="新委托数量"><el-input-number v-model="editForm.qty" :min="100" :step="100" style="width:100%" /></el-form-item></el-form><template #footer><el-button @click="dialog = ''">取消</el-button><el-button type="primary" :loading="saving" @click="submit">保存改单</el-button></template></el-dialog>
    <el-dialog :model-value="dialog === 'execute'" title="按日撮合" width="440px" @update:model-value="dialog = ''"><el-alert title="按成交量 × 参与率计算单日成交上限，可能产生部分成交；成交会生成真实凭证。" type="warning" :closable="false" class="page-notice" /><el-form label-position="top"><el-form-item label="交易日期"><el-date-picker v-model="executeForm.tradeDate" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item><el-form-item label="参与率（0~1）"><el-input-number v-model="executeForm.participationRate" :min="0.01" :max="1" :step="0.01" :precision="2" style="width:100%" /></el-form-item></el-form><template #footer><el-button @click="dialog = ''">取消</el-button><el-button type="primary" :loading="saving" @click="submit">确认撮合</el-button></template></el-dialog>
    <el-drawer v-model="detailVisible" title="委托详情与成交" size="55%"><pre class="json-panel">{{ JSON.stringify(detail, null, 2) }}</pre></el-drawer>
  </section>
</template>
