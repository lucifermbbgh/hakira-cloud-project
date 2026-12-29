<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getTradeOpsLogs, getTradeOpsOverview } from '@/api/strategy'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const action = ref('')
const requestState = useRequest(async () => {
  const [overview, logs] = await Promise.all([getTradeOpsOverview(), getTradeOpsLogs({ action: action.value || undefined, limit: 50 })])
  return { overview, logs }
})
const data = computed(() => requestState.data.value)
async function load(): Promise<void> { await requestState.execute() }
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="交易运营与操作流水" description="查看委托、成交、账户、策略和开放风险告警的运营概览" />
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value && !requestState.error.value" @retry="load">
      <template v-if="data">
        <div class="metric-grid">
          <div class="metric-card"><div class="metric-card__label">委托 / 成交</div><div class="metric-card__value">{{ data.overview.orderTotal }} / {{ data.overview.fills }}</div><div class="metric-card__hint">最近成交日 {{ data.overview.lastFillDate }}</div></div>
          <div class="metric-card"><div class="metric-card__label">交易账户</div><div class="metric-card__value">{{ data.overview.accounts }}</div><div class="metric-card__hint">按账户分账</div></div>
          <div class="metric-card"><div class="metric-card__label">策略运行</div><div class="metric-card__value">{{ data.overview.strategyRuns }}</div><div class="metric-card__hint">BACKTEST + PAPER</div></div>
          <div class="metric-card"><div class="metric-card__label">开放风险告警</div><div class="metric-card__value audit-open-count">{{ data.overview.openRiskAlerts }}</div><div class="metric-card__hint">生成于 {{ formatDateTime(data.overview.generatedAt) }}</div></div>
        </div>
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">委托状态分布</div></template>
          <div class="ops-status-list"><div v-for="(count, status) in data.overview.ordersByStatus" :key="status"><StatusTag :status="status" /><strong>{{ count }}</strong></div></div>
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never">
          <template #header><div class="panel-title">操作流水 <small>最近 {{ data.logs.length }} 条 · 限量接口无 total</small></div></template>
          <el-form inline @submit.prevent="load" class="filter-form"><el-form-item label="操作类型"><el-input v-model="action" clearable placeholder="例如 ORDER_CREATED" style="width: 240px" /></el-form-item><el-form-item><el-button native-type="submit" type="primary">筛选</el-button></el-form-item></el-form>
          <el-alert v-if="data.logs.length === 50" title="仅展示最近 50 条；当前接口未提供 total 或服务端分页，不能据此判断全部记录数。" type="info" :closable="false" class="page-notice" />
          <el-table :data="data.logs" border stripe row-key="id" max-height="620">
            <el-table-column label="时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.occurredAt) }}</template></el-table-column>
            <el-table-column prop="operator" label="操作人" width="140" /><el-table-column prop="action" label="操作" min-width="190" />
            <el-table-column label="实体" min-width="250"><template #default="{ row }"><div class="subject-cell"><span>{{ row.entityType }}</span><strong class="entry-id">{{ row.entityId }}</strong></div></template></el-table-column>
            <el-table-column prop="detail" label="详情" min-width="300" show-overflow-tooltip />
          </el-table>
        </el-card>
      </template>
    </DataState>
  </section>
</template>
