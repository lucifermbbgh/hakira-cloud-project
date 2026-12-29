<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, ref, watch } from 'vue'

import { createQuantRule, runQuantRule, updateQuantRule } from '@/api/quant'
import type { QuantRule, QuantRulePayload, QuantRunDetail } from '@/api/quant'
import { getErrorMessage } from '@/api/result'

const props = defineProps<{
  rules: QuantRule[]
  metrics: { metricCode: string; metricName: string }[]
  industries: { industryCode: string; industryName: string }[]
  selectedRuleId: string
  canManage: boolean
}>()
const emit = defineEmits<{ select: [string]; saved: [string]; run: [QuantRunDetail] }>()
const blankRule = (): QuantRulePayload => ({ ruleId: '', ruleName: '', ruleType: 'SCORE', logicOp: 'AND', industryCode: 'SW21-MED', description: '', topN: 10, status: 'DRAFT', items: [] })
const draft = ref<QuantRulePayload>(blankRule())
const editingId = ref('')
const saving = ref(false)
const running = ref(false)
const tradeDate = ref('2026-12-22')
const weightTotal = computed(() => draft.value.items.reduce((sum, item) => sum + Number(item.weight || 0), 0))
function choose(ruleId: string): void {
  const rule = props.rules.find((item) => item.ruleId === ruleId)
  if (!rule) return
  editingId.value = rule.ruleId
  draft.value = { ruleId: rule.ruleId, ruleName: rule.ruleName, ruleType: rule.ruleType === 'TRIGGER' ? 'TRIGGER' : 'SCORE', logicOp: rule.logicOp, industryCode: rule.industryCode, description: rule.description, topN: rule.topN, status: rule.status, items: rule.items.map((item) => ({ ...item })) }
  emit('select', ruleId)
}
function newRule(): void { editingId.value = ''; draft.value = blankRule(); emit('select', '') }
function addItem(): void {
  draft.value.items.push({ metricCode: props.metrics[0]?.metricCode || '', operator: '>', threshold1: 0, weight: 10, seq: draft.value.items.length + 1 })
}
async function save(): Promise<void> {
  if (!draft.value.ruleName.trim() || !draft.value.items.length || draft.value.items.some((item) => !item.metricCode)) { ElMessage.warning('请填写规则名称并至少配置一个有效指标项'); return }
  try { await ElMessageBox.confirm(editingId.value ? '保存将升级规则版本并整体替换指标项，是否继续？' : '确认创建该量化规则？', '保存规则', { type: 'warning' }) } catch { return }
  saving.value = true
  try {
    const payload = { ...draft.value, topN: draft.value.ruleType === 'SCORE' ? draft.value.topN : undefined, items: draft.value.items.map((item, index) => ({ ...item, seq: index + 1 })) }
    if (editingId.value) await updateQuantRule(editingId.value, payload)
    else await createQuantRule(payload)
    ElMessage.success('规则保存成功')
    emit('saved', editingId.value || draft.value.ruleId || '')
  } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { saving.value = false }
}
async function run(): Promise<void> {
  if (!editingId.value) return
  try { await ElMessageBox.confirm(`将在 ${tradeDate.value} 运行规则并保存真实结果，是否继续？`, '运行量化规则', { type: 'warning' }) } catch { return }
  running.value = true
  try { const detail = await runQuantRule(editingId.value, tradeDate.value); ElMessage.success('规则运行完成'); emit('run', detail) } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { running.value = false }
}
watch(() => props.selectedRuleId, (id) => { if (id && id !== editingId.value) choose(id) }, { immediate: true })
watch(() => draft.value.ruleType, (type) => {
  draft.value.items = draft.value.items.map((item) => type === 'SCORE' ? { seq: item.seq, metricCode: item.metricCode, weight: item.weight || 10 } : { seq: item.seq, metricCode: item.metricCode, operator: item.operator || '>', threshold1: item.threshold1 ?? 0, threshold2: item.threshold2 })
})
</script>

<template>
  <div class="quant-rule-layout">
    <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">规则列表 <el-button link type="primary" @click="newRule">新建</el-button></div></template>
      <el-table :data="rules" border stripe height="560" highlight-current-row @row-click="(row: QuantRule) => choose(row.ruleId)"><el-table-column label="规则" min-width="230"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.ruleName }}</strong><span class="entry-id">{{ row.ruleId }}</span></div></template></el-table-column><el-table-column prop="ruleType" label="类型" width="90" /><el-table-column prop="version" label="版本" width="70" align="right" /><el-table-column prop="status" label="状态" width="90" /></el-table>
    </el-card>
    <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">{{ editingId ? '编辑规则' : '新建规则' }} <small v-if="editingId">{{ editingId }}</small></div></template>
      <el-alert v-if="!canManage" title="当前用户没有 QUANT_MANAGE 权限；权限调整后请重新登录。" type="warning" :closable="false" class="page-notice" />
      <el-form label-position="top"><div class="form-grid-2"><el-form-item label="规则名称" required><el-input v-model="draft.ruleName" :disabled="!canManage" /></el-form-item><el-form-item label="规则 ID（新建可留空）"><el-input v-model="draft.ruleId" :disabled="!!editingId || !canManage" /></el-form-item><el-form-item label="规则类型"><el-radio-group v-model="draft.ruleType" :disabled="!canManage"><el-radio-button value="TRIGGER">TRIGGER</el-radio-button><el-radio-button value="SCORE">SCORE</el-radio-button></el-radio-group></el-form-item><el-form-item label="行业"><el-select v-model="draft.industryCode" :disabled="!canManage" style="width:100%"><el-option v-for="item in industries" :key="item.industryCode" :label="item.industryName" :value="item.industryCode" /></el-select></el-form-item><el-form-item v-if="draft.ruleType === 'TRIGGER'" label="逻辑关系"><el-radio-group v-model="draft.logicOp" :disabled="!canManage"><el-radio-button value="AND">AND</el-radio-button><el-radio-button value="OR">OR</el-radio-button></el-radio-group></el-form-item><el-form-item v-else label="Top N"><el-input-number v-model="draft.topN" :min="1" :disabled="!canManage" /></el-form-item><el-form-item label="状态"><el-select v-model="draft.status" :disabled="!canManage"><el-option label="草稿" value="DRAFT" /><el-option label="启用" value="ACTIVE" /></el-select></el-form-item></div><el-form-item label="说明"><el-input v-model="draft.description" type="textarea" :rows="2" :disabled="!canManage" /></el-form-item></el-form>
      <div class="coverage-toolbar"><strong>指标项</strong><div><span v-if="draft.ruleType === 'SCORE'" class="text-muted">权重合计 {{ weightTotal }}</span><el-button :disabled="!canManage" @click="addItem">添加指标</el-button></div></div>
      <el-table :data="draft.items" border stripe><el-table-column label="指标" min-width="210"><template #default="{ row }"><el-select v-model="row.metricCode" :disabled="!canManage" style="width:100%"><el-option v-for="metric in metrics" :key="metric.metricCode" :label="`${metric.metricCode} · ${metric.metricName}`" :value="metric.metricCode" /></el-select></template></el-table-column><template v-if="draft.ruleType === 'TRIGGER'"><el-table-column label="运算符" width="110"><template #default="{ row }"><el-select v-model="row.operator" :disabled="!canManage"><el-option v-for="op in ['>','>=','<','<=','=','BETWEEN']" :key="op" :label="op" :value="op" /></el-select></template></el-table-column><el-table-column label="阈值 1" width="150"><template #default="{ row }"><el-input-number v-model="row.threshold1" :disabled="!canManage" style="width:100%" /></template></el-table-column><el-table-column v-if="draft.items.some((item) => item.operator === 'BETWEEN')" label="阈值 2" width="150"><template #default="{ row }"><el-input-number v-model="row.threshold2" :disabled="!canManage" style="width:100%" /></template></el-table-column></template><el-table-column v-else label="权重" width="150"><template #default="{ row }"><el-input-number v-model="row.weight" :min="0" :disabled="!canManage" style="width:100%" /></template></el-table-column><el-table-column label="操作" width="80"><template #default="{ $index }"><el-button link type="danger" :disabled="!canManage" @click="draft.items.splice($index, 1)">删除</el-button></template></el-table-column></el-table>
      <div class="template-editor-footer"><div><el-date-picker v-model="tradeDate" value-format="YYYY-MM-DD" :clearable="false" style="width: 160px" /><el-button :disabled="!canManage || !editingId" :loading="running" @click="run">运行规则</el-button></div><el-button type="primary" :disabled="!canManage" :loading="saving" @click="save">保存规则</el-button></div>
    </el-card>
  </div>
</template>
