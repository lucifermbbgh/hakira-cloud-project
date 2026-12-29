<script setup lang="ts">
import dayjs from 'dayjs'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, reactive, ref, watch } from 'vue'

import { createQuantDecision } from '@/api/quant'
import type { CreateQuantDecisionPayload, QuantDecision, QuantRule, QuantRun } from '@/api/quant'
import { getErrorMessage } from '@/api/result'
import { useTradeAccountStore } from '@/stores/tradeAccount'

const props = defineProps<{ modelValue: boolean; run: QuantRun; rule?: QuantRule; canManage: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [boolean]; created: [QuantDecision] }>()
const accountStore = useTradeAccountStore()
const today = dayjs().format('YYYY-MM-DD')
const saving = ref(false)
const accountError = ref('')
const form = reactive({ accountId: '', totalBudget: 100000, maxItems: 10, note: '', backfillReason: '', exitPolicy: '{"takeProfitNetPct":0.005,"stopLossPct":0.03,"stopRule":"T+1_OPEN_GAP_OR_INTRADAY","timeExit":"T+1_CLOSE"}' })
const visible = computed({ get: () => props.modelValue, set: (value: boolean) => emit('update:modelValue', value) })
const historical = computed(() => props.run.tradeDate !== today)
const sourceRuleName = computed(() => props.rule?.ruleName || props.run.ruleId)
const validationMessage = computed(() => {
  if (!props.canManage) return '需要 QUANT_MANAGE 权限'
  if (props.run.status !== 'DONE') return '只有 DONE 的运行批次可以创建决策'
  if (props.run.hitCount <= 0) return '该批次没有入选或命中标的，不能创建决策'
  if (!form.accountId) return '请选择交易账户'
  if (form.totalBudget <= 0) return '总预算必须大于 0'
  if (historical.value && !form.backfillReason.trim()) return '历史回补必须填写原因'
  return ''
})

async function initialize(): Promise<void> {
  Object.assign(form, { accountId: '', totalBudget: 100000, maxItems: Math.max(1, Math.min(props.run.topN ?? props.run.hitCount, props.run.hitCount)), note: '', backfillReason: '', exitPolicy: '{"takeProfitNetPct":0.005,"stopLossPct":0.03,"stopRule":"T+1_OPEN_GAP_OR_INTRADAY","timeExit":"T+1_CLOSE"}' })
  accountError.value = ''
  try {
    await accountStore.load()
    form.accountId = accountStore.selectedAccountId || accountStore.accounts[0]?.accountId || ''
  } catch (error) {
    accountError.value = getErrorMessage(error)
  }
}
watch(() => props.modelValue, (value) => { if (value) void initialize() }, { immediate: true })

async function create(): Promise<void> {
  if (validationMessage.value) { ElMessage.warning(validationMessage.value); return }
  let exitPolicy: Record<string, unknown>
  try { exitPolicy = JSON.parse(form.exitPolicy) } catch { ElMessage.warning('退出策略必须是有效 JSON'); return }
  const modeText = historical.value ? '历史回补 BUY DRAFT（非正式前瞻样本）' : '今日 BUY DRAFT'
  try { await ElMessageBox.confirm(`将从 ${sourceRuleName.value} 的 ${props.run.runId} 创建${modeText}，账户 ${form.accountId}，预算 ${form.totalBudget}，最多 ${form.maxItems} 只。不会自动确认或下单，是否继续？`, '确认创建来源与预算', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    const payload: CreateQuantDecisionPayload = { runId: props.run.runId, accountId: form.accountId, totalBudget: form.totalBudget, maxItems: form.maxItems, note: form.note || undefined, exitPolicy }
    if (historical.value) { payload.backfill = true; payload.backfillReason = form.backfillReason.trim() }
    const result = await createQuantDecision(payload)
    ElMessage.success('BUY DRAFT 已创建，尚未确认或下单')
    visible.value = false
    emit('created', result.decision)
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
</script>

<template>
  <el-dialog v-model="visible" title="从已选运行批次创建 BUY 草案" width="680px" data-testid="run-decision-create-dialog">
    <el-alert title="只使用下方这个规则运行的入选/命中结果生成 DRAFT；不会自动确认、关联委托或下单。" type="info" :closable="false" class="page-notice" />
    <el-descriptions :column="2" border size="small" class="run-create-source" data-testid="run-create-source">
      <el-descriptions-item label="来源规则" :span="2">{{ sourceRuleName }} · {{ props.run.ruleId }} / v{{ props.run.ruleVersion }}</el-descriptions-item>
      <el-descriptions-item label="来源 runId" :span="2"><span class="entry-id">{{ props.run.runId }}</span></el-descriptions-item>
      <el-descriptions-item label="数据日期">{{ props.run.tradeDate }}</el-descriptions-item>
      <el-descriptions-item label="行业">{{ props.run.industryCode }}</el-descriptions-item>
      <el-descriptions-item label="运行状态">{{ props.run.status }}</el-descriptions-item>
      <el-descriptions-item label="入选 / 命中">{{ props.run.hitCount }} 只<span v-if="props.run.topN"> · Top {{ props.run.topN }}</span></el-descriptions-item>
    </el-descriptions>
    <el-alert v-if="historical" :title="`该批次数据日期 ${props.run.tradeDate} 不是今天 ${today}。创建后属于 BACKFILL 历史回补，不是正式前瞻样本，必须填写回补原因。`" type="warning" :closable="false" class="page-notice" />
    <el-alert v-if="accountError" :title="accountError" type="error" :closable="false" class="page-notice" />
    <el-form label-position="top" @submit.prevent>
      <div class="form-grid-2">
        <el-form-item label="交易账户" required><el-select v-model="form.accountId" :loading="accountStore.loading" filterable style="width: 100%"><el-option v-for="account in accountStore.accounts" :key="account.accountId" :label="`${account.name}（${account.accountId}）`" :value="account.accountId" /></el-select></el-form-item>
        <el-form-item label="总预算（元）" required><el-input-number v-model="form.totalBudget" :min="0.01" :precision="2" style="width: 100%" /></el-form-item>
        <el-form-item label="最大标的数"><el-input-number v-model="form.maxItems" :min="1" :max="Math.max(1, props.run.hitCount)" style="width: 100%" /></el-form-item>
        <el-form-item v-if="historical" label="历史回补原因" required><el-input v-model="form.backfillReason" placeholder="说明为何使用历史批次回补" data-testid="backfill-reason" /></el-form-item>
      </div>
      <el-form-item label="退出策略 JSON"><el-input v-model="form.exitPolicy" type="textarea" :rows="4" /></el-form-item>
      <el-form-item label="备注（可选）"><el-input v-model="form.note" type="textarea" :rows="2" /></el-form-item>
    </el-form>
    <el-alert v-if="validationMessage" :title="validationMessage" type="warning" :closable="false" class="page-notice" />
    <template #footer><el-button @click="visible = false">取消</el-button><el-button type="primary" :loading="saving" :disabled="!!validationMessage || !!accountError" data-testid="submit-run-decision" @click="create">创建 BUY DRAFT</el-button></template>
  </el-dialog>
</template>

<style scoped>
.run-create-source { margin-bottom: 16px; }
</style>
