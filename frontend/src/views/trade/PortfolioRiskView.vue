<script setup lang="ts">
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, ref } from 'vue'

import { acknowledgeRiskAlert, getPortfolio, getPortfolioRisk, getPortfolios, getRebalanceAdvice, getRiskAlerts } from '@/api/portfolio'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatPercent } from '@/utils/formatPercent'

const selectedId = ref('')
const ackLoading = ref(false)
const requestState = useRequest(async () => {
  const portfolios = await getPortfolios()
  if (!portfolios.some((item) => item.portfolioId === selectedId.value)) selectedId.value = portfolios[0]?.portfolioId ?? ''
  if (!selectedId.value) return { portfolios, detail: undefined, rebalance: undefined, risk: undefined, alerts: await getRiskAlerts({ limit: 200 }) }
  const [detail, rebalance, risk, alerts] = await Promise.all([
    getPortfolio(selectedId.value), getRebalanceAdvice(selectedId.value), getPortfolioRisk(selectedId.value), getRiskAlerts({ portfolioId: selectedId.value, limit: 200 }),
  ])
  return { portfolios, detail, rebalance, risk, alerts }
})
const data = computed(() => requestState.data.value)
async function load(): Promise<void> { await requestState.execute() }
async function ack(alertId: string): Promise<void> {
  try { await ElMessageBox.confirm('确认该风险告警吗？', '确认告警', { type: 'warning' }) } catch { return }
  ackLoading.value = true
  try { await acknowledgeRiskAlert(alertId); ElMessage.success('告警已确认'); await load() } catch (error) { ElMessage.error(getErrorMessage(error)) } finally { ackLoading.value = false }
}
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="组合与风控" description="比较目标与当前权重，查看再平衡建议、风控限额和真实告警" />
    <el-card class="panel-card filter-card" shadow="never"><el-form inline><el-form-item label="投资组合"><el-select v-model="selectedId" style="width: 280px" @change="load"><el-option v-for="item in data?.portfolios" :key="item.portfolioId" :label="`${item.name}（${item.portfolioId}）`" :value="item.portfolioId" /></el-select></el-form-item></el-form></el-card>
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data?.portfolios.length && !requestState.loading.value" empty-text="暂无投资组合" @retry="load">
      <template v-if="data?.detail">
        <div class="metric-grid">
          <div class="metric-card"><div class="metric-card__label">组合权益</div><div class="metric-card__value"><MoneyText :value="data.detail.equity" /></div><div class="metric-card__hint">{{ data.detail.accountId }}</div></div>
          <div class="metric-card"><div class="metric-card__label">当前总仓位</div><div class="metric-card__value">{{ formatPercent(data.detail.totalPositionRatio) }}</div><div class="metric-card__hint">目标 {{ formatPercent(data.detail.totalTargetWeight) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">单标的上限</div><div class="metric-card__value">{{ formatPercent(data.detail.riskLimit?.maxSingleWeight) }}</div><div class="metric-card__hint">总仓位上限 {{ formatPercent(data.detail.riskLimit?.maxTotalPosition) }}</div></div>
          <div class="metric-card"><div class="metric-card__label">风控结论</div><div class="metric-card__value"><StatusTag :status="data.risk?.status" /></div><div class="metric-card__hint">{{ data.risk?.violations?.length || 0 }} 个违规项</div></div>
        </div>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">目标权重 vs 当前持仓</div></template>
          <el-table :data="data.detail.items ?? []" border stripe row-key="code"><el-table-column label="标的" min-width="170"><template #default="{ row }"><div class="subject-cell"><strong>{{ row.code }}</strong><span>{{ row.name }}</span></div></template></el-table-column><el-table-column label="目标权重" width="120" align="right"><template #default="{ row }">{{ formatPercent(row.targetWeight) }}</template></el-table-column><el-table-column label="当前权重" width="120" align="right"><template #default="{ row }">{{ formatPercent(row.currentWeight) }}</template></el-table-column><el-table-column prop="quantity" label="数量" width="110" align="right" /><el-table-column label="市值" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.marketValue" /></template></el-table-column><el-table-column label="盈亏比例" width="120" align="right"><template #default="{ row }">{{ formatPercent(row.pnlPct) }}</template></el-table-column><el-table-column label="止损/止盈" min-width="140"><template #default="{ row }"><el-tag v-if="row.stopLossTriggered" type="danger">止损</el-tag><el-tag v-else-if="row.takeProfitTriggered" type="success">止盈</el-tag><span v-else>--</span></template></el-table-column></el-table>
        </el-card>
        <div class="dashboard-grid reconcile-panel">
          <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">再平衡建议</div></template><el-table :data="data.rebalance?.suggestions ?? []" border stripe><el-table-column prop="code" label="标的" width="110" /><el-table-column label="方向" width="90"><template #default="{ row }"><StatusTag :status="row.side" /></template></el-table-column><el-table-column prop="targetQty" label="目标数量" min-width="110" align="right" /><el-table-column prop="quantity" label="调整数量" min-width="110" align="right" /><el-table-column label="估算金额" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.amount" /></template></el-table-column></el-table></el-card>
          <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">风控违规项</div></template><el-empty v-if="!data.risk?.violations?.length" description="当前无违规项" /><el-alert v-for="item in data.risk.violations" v-else :key="String(item.ruleType) + String(item.code)" :title="item.message" :type="item.severity === 'HIGH' ? 'error' : 'warning'" show-icon :closable="false" class="page-notice" /></el-card>
        </div>
        <el-card class="panel-card reconcile-panel" shadow="never" v-loading="ackLoading"><template #header><div class="panel-title">风险告警 <small>最近 {{ data.alerts.length }} 条</small></div></template><el-table :data="data.alerts" border stripe row-key="alertId"><el-table-column prop="tradeDate" label="日期" width="115" /><el-table-column prop="code" label="标的" width="105" /><el-table-column prop="ruleType" label="规则" min-width="160" /><el-table-column prop="message" label="告警内容" min-width="330" show-overflow-tooltip /><el-table-column label="严重度" width="100"><template #default="{ row }"><StatusTag :status="row.severity" /></template></el-table-column><el-table-column prop="status" label="状态" width="100" /><el-table-column label="操作" width="100"><template #default="{ row }"><el-button v-if="row.status === 'OPEN'" link type="primary" @click="ack(row.alertId)">确认</el-button><span v-else>--</span></template></el-table-column></el-table></el-card>
      </template>
    </DataState>
  </section>
</template>
