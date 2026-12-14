<script setup lang="ts">
import dayjs from 'dayjs'
import type { FormInstance, FormRules } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'

import { postEntry } from '@/api/entry'
import type { JournalEntry } from '@/api/entry'
import { getErrorMessage } from '@/api/result'
import VoucherLinesEditor from '@/components/accounting/VoucherLinesEditor.vue'
import { useDictionaryStore } from '@/stores/dictionary'
import { toEntryLinePayload } from '@/types/accounting'
import type { VoucherFormDraft, VoucherLineDraft } from '@/types/accounting'
import { getVoucherTotals, validateVoucherLines } from '@/utils/voucherValidation'

const emit = defineEmits<{
  saved: [entry: JournalEntry]
  cancel: []
}>()

const dictionary = useDictionaryStore()
const formRef = ref<FormInstance>()
const saving = ref(false)
const error = ref('')

function createLine(): VoucherLineDraft {
  return {
    accountCode: '', accountName: '', description: '',
    debitAmount: '0.00', creditAmount: '0.00', aux: [],
  }
}

const form = reactive<VoucherFormDraft>({
  voucherNo: '',
  entryDate: dayjs().format('YYYY-MM-DD'),
  description: '',
  draft: false,
  entries: [createLine(), createLine()],
})
const rules: FormRules = {
  entryDate: [{ required: true, message: '请选择凭证日期', trigger: 'change' }],
  description: [{ required: true, message: '请输入凭证摘要', trigger: 'blur' }],
}
const totals = computed(() => getVoucherTotals(form.entries))

async function loadDictionary(): Promise<void> {
  try {
    await dictionary.load()
  } catch {
    // Store 中保留错误信息，由页面展示。
  }
}

async function submit(): Promise<void> {
  if (saving.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  const lineError = validateVoucherLines(form.entries)
  if (lineError) {
    error.value = lineError
    return
  }
  saving.value = true
  error.value = ''
  try {
    const entry = await postEntry({
      voucherNo: form.voucherNo || undefined,
      entryDate: form.entryDate,
      description: form.description,
      draft: form.draft,
      entries: form.entries.map((line) => toEntryLinePayload(line, dictionary.auxDimensions)),
    })
    emit('saved', entry)
  } catch (reason) {
    error.value = getErrorMessage(reason)
  } finally {
    saving.value = false
  }
}

onMounted(loadDictionary)
</script>

<template>
  <el-alert v-if="dictionary.error" :title="dictionary.error" type="error" show-icon :closable="false" class="form-alert">
    <el-button link type="primary" @click="loadDictionary">重新加载字典</el-button>
  </el-alert>
  <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="form-alert" />
  <el-form ref="formRef" :model="form" :rules="rules" label-width="90px" v-loading="dictionary.loading">
    <div class="voucher-form-grid">
      <el-form-item label="凭证号" prop="voucherNo">
        <el-input v-model="form.voucherNo" placeholder="可选，按后端规则处理" maxlength="50" />
      </el-form-item>
      <el-form-item label="凭证日期" prop="entryDate">
        <el-date-picker v-model="form.entryDate" type="date" value-format="YYYY-MM-DD" placeholder="选择日期" style="width: 100%" />
      </el-form-item>
      <el-form-item label="凭证摘要" prop="description" class="voucher-form-description">
        <el-input v-model="form.description" placeholder="请输入凭证摘要" maxlength="200" />
      </el-form-item>
    </div>
    <el-form-item label="分录明细" required class="voucher-lines-form-item">
      <VoucherLinesEditor v-model:lines="form.entries" :subjects="dictionary.subjects" :dimensions="dictionary.auxDimensions" />
    </el-form-item>
    <div class="voucher-form-footer">
      <el-checkbox v-model="form.draft">保存为草稿</el-checkbox>
      <span :class="totals.balanced ? 'balance-success' : 'balance-error'">
        {{ totals.balanced ? '借贷已平衡' : '提交前须保证借贷平衡' }}
      </span>
      <div>
        <el-button @click="emit('cancel')">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存凭证</el-button>
      </div>
    </div>
  </el-form>
</template>
