<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getChainBlocks, getChainReconciles, verifyChain } from '@/api/chain'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const page = ref(1)
const size = ref(20)
const requestState = useRequest(async () => {
  const [verification, blocks, reconciles] = await Promise.all([verifyChain(), getChainBlocks({ page: page.value, size: size.value }), getChainReconciles(50)])
  return { verification, blocks, reconciles }
})
const data = computed(() => requestState.data.value)
async function load(): Promise<void> { await requestState.execute() }
onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="链上存证与完整性校验" description="查看本地哈希账本、Merkle 锚定和当前账簿重算比对；业务明文不写入链上" />
    <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data && !requestState.loading.value" @retry="load">
      <template v-if="data">
        <el-alert :title="data.verification.valid ? '链完整性与已存证数据哈希校验全部通过' : '链校验存在问题，请检查 issues'" :type="data.verification.valid ? 'success' : 'error'" show-icon :closable="false" class="page-notice" />
        <div class="metric-grid">
          <div class="metric-card"><div class="metric-card__label">区块 / 记录</div><div class="metric-card__value">{{ data.verification.blockCount }} / {{ data.verification.recordCount }}</div><div class="metric-card__hint">链结构 {{ data.verification.chainValid ? '完整' : '异常' }}</div></div>
          <div class="metric-card"><div class="metric-card__label">凭证匹配</div><div class="metric-card__value">{{ data.verification.matchedVouchers }} / {{ data.verification.voucherRecords }}</div><div class="metric-card__hint">不匹配 {{ data.verification.mismatchedVouchers }}</div></div>
          <div class="metric-card"><div class="metric-card__label">审计匹配</div><div class="metric-card__value">{{ data.verification.matchedAudit }} / {{ data.verification.auditRecords }}</div><div class="metric-card__hint">不匹配 {{ data.verification.mismatchedAudit }}</div></div>
          <div class="metric-card"><div class="metric-card__label">校验时间</div><div class="metric-card__value chain-time">{{ formatDateTime(data.verification.checkedAt) }}</div><div class="metric-card__hint">未存证凭证 {{ data.verification.unanchoredVouchers }}</div></div>
        </div>
        <el-card class="panel-card" shadow="never"><template #header><div class="panel-title">区块列表</div></template>
          <el-table :data="data.blocks.items" border stripe row-key="height"><el-table-column prop="height" label="高度" width="80" align="right" /><el-table-column prop="anchorType" label="类型" width="120" /><el-table-column prop="period" label="期间" width="100" /><el-table-column prop="itemCount" label="记录数" width="90" align="right" /><el-table-column prop="blockHash" label="区块哈希" min-width="300" show-overflow-tooltip /><el-table-column prop="merkleRoot" label="Merkle Root" min-width="300" show-overflow-tooltip /><el-table-column label="时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column></el-table>
          <ServerPagination v-model:page="page" v-model:size="size" :total="data.blocks.total" :loading="requestState.loading.value" @change="load" />
        </el-card>
        <el-card class="panel-card reconcile-panel" shadow="never"><template #header><div class="panel-title">链上/链下对账历史 <small>最近 {{ data.reconciles.length }} 条</small></div></template><el-table :data="data.reconciles" border stripe><el-table-column label="时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column><el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column><el-table-column prop="blockCount" label="区块" width="90" /><el-table-column prop="recordCount" label="记录" width="90" /><el-table-column prop="issueCount" label="问题" width="90" /><el-table-column prop="detail" label="详情" min-width="300" show-overflow-tooltip /></el-table></el-card>
      </template>
    </DataState>
  </section>
</template>
