<script setup lang="ts">
import type { AuditTrace } from '@/api/audit'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useDictionaryStore } from '@/stores/dictionary'
import { formatDate } from '@/utils/formatDate'

defineProps<{ trace: AuditTrace }>()
const dictionary = useDictionaryStore()

function auxName(dimensionCode: string | undefined, valueCode: string | undefined): string {
  const dimension = dictionary.auxDimensions.find((item) => item.code === dimensionCode)
  const value = dimension?.values.find((item) => item.code === valueCode)
  return `${dimension?.name || dimensionCode || '--'}：${value?.name || valueCode || '--'}`
}

dictionary.load().catch(() => undefined)
</script>

<template>
  <div class="trace-detail">
    <el-steps :active="3" align-center finish-status="success" class="trace-steps">
      <el-step title="凭证头" description="凭证与状态" />
      <el-step title="会计分录" description="科目与辅助核算" />
      <el-step title="库存流水" description="关联库存移动" />
    </el-steps>
    <el-card class="panel-card" shadow="never">
      <div class="voucher-detail-heading">
        <div><span class="voucher-detail-heading__label">凭证号</span><h2>{{ trace.voucherNo || '--' }}</h2></div>
        <StatusTag :status="trace.status" />
      </div>
      <el-descriptions :column="3" border>
        <el-descriptions-item label="凭证日期">{{ formatDate(trace.entryDate) }}</el-descriptions-item>
        <el-descriptions-item label="借方合计"><MoneyText :value="trace.totalDebit" /></el-descriptions-item>
        <el-descriptions-item label="贷方合计"><MoneyText :value="trace.totalCredit" /></el-descriptions-item>
        <el-descriptions-item label="摘要" :span="3">{{ trace.description || '--' }}</el-descriptions-item>
        <el-descriptions-item label="凭证 ID" :span="3"><span class="entry-id">{{ trace.entryId || '--' }}</span></el-descriptions-item>
      </el-descriptions>
    </el-card>
    <el-card class="panel-card detail-lines-card" shadow="never">
      <template #header><div class="panel-title">会计分录 <small>{{ trace.lines?.length || 0 }} 行</small></div></template>
      <el-table :data="trace.lines ?? []" border stripe>
        <el-table-column label="科目" min-width="180">
          <template #default="{ row }">
            <div class="subject-cell"><strong>{{ row.subjectCode || '--' }}</strong><span>{{ row.subjectName || '--' }}</span></div>
          </template>
        </el-table-column>
        <el-table-column label="借方金额" min-width="150" align="right">
          <template #default="{ row }"><MoneyText :value="row.debitAmount" /></template>
        </el-table-column>
        <el-table-column label="贷方金额" min-width="150" align="right">
          <template #default="{ row }"><MoneyText :value="row.creditAmount" /></template>
        </el-table-column>
        <el-table-column label="辅助核算" min-width="220">
          <template #default="{ row }">
            <div v-if="row.aux?.length" class="aux-tags">
              <el-tag v-for="item in row.aux" :key="`${item.dimensionCode}-${item.valueCode}`" size="small" effect="plain">
                {{ auxName(item.dimensionCode, item.valueCode) }}
              </el-tag>
            </div>
            <span v-else class="text-muted">--</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-card class="panel-card detail-lines-card" shadow="never">
      <template #header><div class="panel-title">库存流水 <small>{{ trace.movements?.length || 0 }} 条</small></div></template>
      <el-empty v-if="!trace.movements?.length" description="该凭证没有关联库存流水" />
      <el-table v-else :data="trace.movements" border stripe row-key="movementId">
        <el-table-column prop="movementId" label="流水 ID" min-width="190" />
        <el-table-column prop="itemCode" label="物料编码" min-width="130" />
        <el-table-column prop="itemName" label="物料名称" min-width="160" />
        <el-table-column prop="direction" label="方向" width="110" align="center" />
        <el-table-column prop="quantity" label="数量" width="130" align="right" />
      </el-table>
    </el-card>
  </div>
</template>
