<script setup lang="ts">
import { computed } from 'vue'

import type { DailyPnl } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import { sumAmounts } from '@/utils/formatAmount'

const props = withDefaults(defineProps<{
  accountId?: string
  rows: DailyPnl[]
  fromDate?: string
  toDate?: string
  loading?: boolean
  error?: string
}>(), { accountId: '', fromDate: '', toDate: '', loading: false, error: '' })
const emit = defineEmits<{ retry: [] }>()

const netPnl = computed(() => sumAmounts(props.rows.map((item) => item.netPnl)))
const fees = computed(() => sumAmounts(props.rows.map((item) => item.fees)))
const grossPnl = computed(() => sumAmounts(props.rows.map((item) => item.realizedGross)))
const recordDates = computed(() => props.rows.map((item) => item.tradeDate).filter(Boolean).sort())
const firstRecordDate = computed(() => recordDates.value[0] ?? '')
const lastRecordDate = computed(() => recordDates.value.at(-1) ?? '')
const queryRange = computed(() => `${props.fromDate || '最早记录'} 至 ${props.toDate || '今天'}`)
</script>

<template>
  <el-card class="panel-card realized-pnl-card" shadow="never" data-testid="account-realized-pnl">
    <template #header>
      <div class="panel-title">
        <span>账户已实现盈亏 <small>{{ props.accountId || '全部账户' }}</small></span>
        <small>查询区间：{{ queryRange }}</small>
      </div>
    </template>
    <DataState :loading="props.loading && props.rows.length === 0" :error="props.error" :empty="!props.loading && props.rows.length === 0" empty-text="该账户在此区间没有已实现盈亏记录；这不代表其他区间没有盈亏" @retry="emit('retry')">
      <div class="realized-pnl-grid">
        <div class="realized-pnl-metric realized-pnl-metric--primary"><span>累计已实现净盈亏</span><strong><MoneyText :value="netPnl" signed /></strong><small>费后净额</small></div>
        <div class="realized-pnl-metric"><span>累计费用</span><strong><MoneyText :value="fees" /></strong><small>与净盈亏分列</small></div>
        <div class="realized-pnl-metric"><span>已实现毛盈亏</span><strong><MoneyText :value="grossPnl" signed /></strong><small>费用前</small></div>
        <div class="realized-pnl-metric"><span>盈亏记录天数</span><strong>{{ recordDates.length }}</strong><small>实际有记录的自然日</small></div>
      </div>
      <div class="realized-pnl-caption">
        <span>实际记录：{{ firstRecordDate }} 至 {{ lastRecordDate }}</span>
        <span>不含持仓浮动盈亏；与“复盘样本统计”是不同口径，不相加。</span>
      </div>
    </DataState>
  </el-card>
</template>

<style scoped>
.realized-pnl-card { margin-bottom: 18px; }
.realized-pnl-grid { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 14px; }
.realized-pnl-metric { display: flex; flex-direction: column; gap: 5px; padding: 14px 16px; border: 1px solid var(--app-border); border-radius: 9px; background: #f7f9fd; }
.realized-pnl-metric--primary { border-color: #a9c4ff; background: #eef4ff; }
.realized-pnl-metric span { color: var(--app-muted); font-size: 12px; }
.realized-pnl-metric strong { color: #16233c; font-size: 23px; font-variant-numeric: tabular-nums; }
.realized-pnl-metric small, .realized-pnl-caption { color: var(--app-muted); font-size: 11px; }
.realized-pnl-caption { display: flex; flex-wrap: wrap; gap: 8px 24px; margin-top: 13px; }
@media (max-width: 1000px) { .realized-pnl-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 560px) { .realized-pnl-grid { grid-template-columns: 1fr; } }
</style>
