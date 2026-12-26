<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import type { TradeExecutionResult } from '@/api/trade'
import MoneyText from '@/components/common/MoneyText.vue'
import StatusTag from '@/components/common/StatusTag.vue'

const props = defineProps<{ result: TradeExecutionResult }>()
const active = ref('filled')
const sections = computed(() => [
  { key: 'filled', title: `成交 ${props.result.filledCount}`, items: props.result.filled },
  { key: 'rejected', title: `拒绝 ${props.result.rejectedCount}`, items: props.result.rejected },
  { key: 'skipped', title: `跳过 ${props.result.skippedCount}`, items: props.result.skipped },
  { key: 'expired', title: `过期 ${props.result.expiredCount}`, items: props.result.expired },
].filter((section) => section.items.length > 0))
watch(sections, (value) => { active.value = value[0]?.key ?? 'filled' }, { immediate: true })
</script>

<template>
  <div class="execution-result">
    <el-descriptions :column="3" border class="page-notice">
      <el-descriptions-item label="执行日">{{ result.tradeDate }}</el-descriptions-item>
      <el-descriptions-item label="账户">{{ result.accountId || '全部' }}</el-descriptions-item>
      <el-descriptions-item label="扫描">{{ result.scanned }}</el-descriptions-item>
      <el-descriptions-item label="成交">{{ result.filledCount }}</el-descriptions-item>
      <el-descriptions-item label="拒绝 / 跳过">{{ result.rejectedCount }} / {{ result.skippedCount }}</el-descriptions-item>
      <el-descriptions-item label="过期">{{ result.expiredCount }}</el-descriptions-item>
    </el-descriptions>
    <el-empty v-if="!sections.length" description="本次没有需要展示的成交、拒绝、跳过或过期明细" />
    <el-tabs v-else v-model="active">
      <el-tab-pane v-for="section in sections" :key="section.key" :label="section.title" :name="section.key">
        <el-table :data="section.items" border stripe max-height="360">
          <el-table-column prop="orderId" label="委托 ID" min-width="210" />
          <el-table-column v-if="section.key === 'filled'" prop="fillId" label="成交 ID" min-width="220" />
          <el-table-column prop="code" label="标的" width="100" />
          <el-table-column label="方向" width="75"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column>
          <el-table-column v-if="section.key === 'filled'" label="本次数量" width="100" align="right"><template #default="{ row }">{{ row.fillQty ?? '--' }}</template></el-table-column>
          <el-table-column v-else-if="section.key === 'expired'" label="剩余数量" width="100" align="right"><template #default="{ row }">{{ row.remainingQty ?? row.qty ?? '--' }}</template></el-table-column>
          <el-table-column v-else prop="qty" label="委托数量" width="100" align="right" />
          <el-table-column v-if="section.key === 'filled'" prop="fillPrice" label="成交价" width="100" align="right" />
          <el-table-column v-if="section.key === 'filled'" label="成交金额" min-width="125" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column>
          <el-table-column v-if="section.key === 'filled'" label="状态" width="125"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column v-if="section.key === 'filled'" prop="voucherNo" label="凭证号" min-width="150"><template #default="{ row }">{{ row.voucherNo || '--' }}</template></el-table-column>
          <el-table-column v-else prop="reason" label="原因" min-width="260" show-overflow-tooltip />
        </el-table>
      </el-tab-pane>
    </el-tabs>
  </div>
</template>
