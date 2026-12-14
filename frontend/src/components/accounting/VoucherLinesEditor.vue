<script setup lang="ts">
import { Delete, Plus } from '@element-plus/icons-vue'
import { computed } from 'vue'

import type { AuxDimensionOption, SubjectOption } from '@/api/dictionary'
import MoneyText from '@/components/common/MoneyText.vue'
import type { VoucherLineDraft } from '@/types/accounting'
import { getVoucherTotals } from '@/utils/voucherValidation'

const props = defineProps<{
  subjects: SubjectOption[]
  dimensions: AuxDimensionOption[]
}>()
const lines = defineModel<VoucherLineDraft[]>('lines', { required: true })
const totals = computed(() => getVoucherTotals(lines.value))

function createLine(): VoucherLineDraft {
  return {
    accountCode: '', accountName: '', description: '',
    debitAmount: '0.00', creditAmount: '0.00', aux: [],
  }
}

function addLine(): void {
  lines.value.push(createLine())
}

function removeLine(index: number): void {
  if (lines.value.length <= 2) return
  lines.value.splice(index, 1)
}

function selectSubject(line: VoucherLineDraft, code: string): void {
  line.accountName = props.subjects.find((subject) => subject.code === code)?.name ?? ''
}

function auxValue(line: VoucherLineDraft, dimensionCode: string): string {
  return line.aux.find((item) => item.dimensionCode === dimensionCode)?.valueCode ?? ''
}

function setAuxValue(line: VoucherLineDraft, dimensionCode: string, valueCode: string): void {
  line.aux = line.aux.filter((item) => item.dimensionCode !== dimensionCode)
  if (valueCode) line.aux.push({ dimensionCode, valueCode })
}
</script>

<template>
  <div class="voucher-lines-editor">
    <el-table :data="lines" border class="voucher-lines-table">
      <el-table-column type="expand" width="42">
        <template #default="{ row }">
          <div class="aux-editor">
            <template v-if="dimensions.length">
              <div v-for="dimension in dimensions" :key="dimension.code" class="aux-editor__item">
                <label>{{ dimension.name }}</label>
                <el-select
                  :model-value="auxValue(row, dimension.code)"
                  clearable
                  filterable
                  placeholder="不设置"
                  @change="setAuxValue(row, dimension.code, $event)"
                >
                  <el-option
                    v-for="value in dimension.values"
                    :key="value.code"
                    :label="value.name + '（' + value.code + '）'"
                    :value="value.code"
                  />
                </el-select>
              </div>
            </template>
            <el-empty v-else description="暂无辅助核算维度" :image-size="60" />
          </div>
        </template>
      </el-table-column>
      <el-table-column label="会计科目" min-width="240">
        <template #default="{ row }">
          <el-select
            v-model="row.accountCode"
            filterable
            placeholder="请选择科目"
            @change="selectSubject(row, $event)"
          >
            <el-option
              v-for="subject in subjects"
              :key="subject.code"
              :label="subject.code + ' ' + subject.name"
              :value="subject.code"
            />
          </el-select>
        </template>
      </el-table-column>
      <el-table-column label="摘要" min-width="220">
        <template #default="{ row }"><el-input v-model="row.description" placeholder="分录摘要" maxlength="200" /></template>
      </el-table-column>
      <el-table-column label="借方金额" min-width="160" align="right">
        <template #default="{ row }"><el-input v-model="row.debitAmount" inputmode="decimal" class="amount-input" placeholder="0.00" /></template>
      </el-table-column>
      <el-table-column label="贷方金额" min-width="160" align="right">
        <template #default="{ row }"><el-input v-model="row.creditAmount" inputmode="decimal" class="amount-input" placeholder="0.00" /></template>
      </el-table-column>
      <el-table-column label="" width="54" align="center">
        <template #default="{ $index }">
          <el-button :icon="Delete" text type="danger" :disabled="lines.length <= 2" aria-label="删除分录" @click="removeLine($index)" />
        </template>
      </el-table-column>
    </el-table>
    <div class="voucher-lines-footer">
      <el-button :icon="Plus" text type="primary" @click="addLine">添加分录</el-button>
      <span class="aux-hint">点击行首箭头设置辅助核算</span>
      <div class="voucher-totals">
        <span>借方合计 <MoneyText :value="totals.debit" /></span>
        <span>贷方合计 <MoneyText :value="totals.credit" /></span>
        <el-tag :type="totals.balanced ? 'success' : 'danger'">{{ totals.balanced ? '借贷平衡' : '借贷不平衡' }}</el-tag>
      </div>
    </div>
  </div>
</template>
