<script setup lang="ts">
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { executeEntryAction, getEntry } from '@/api/entry'
import type { EntryAction } from '@/api/entry'
import { getErrorMessage } from '@/api/result'
import MoneyText from '@/components/common/MoneyText.vue'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { useDictionaryStore } from '@/stores/dictionary'
import { availableEntryActions, entryActionMeta } from '@/utils/entryActions'
import { formatDate } from '@/utils/formatDate'

const route = useRoute()
const router = useRouter()
const dictionary = useDictionaryStore()
const detailRequest = useRequest(getEntry)
const entry = computed(() => detailRequest.data.value)
const actionLoading = ref(false)
const entryId = computed(() => String(route.params.entryId || ''))

async function load(): Promise<void> {
  if (entryId.value) await detailRequest.execute(entryId.value)
}

function auxName(dimensionCode: string | undefined, valueCode: string | undefined): string {
  const dimension = dictionary.auxDimensions.find((item) => item.code === dimensionCode)
  const value = dimension?.values.find((item) => item.code === valueCode)
  return (dimension?.name || dimensionCode || '--') + '：' + (value?.name || valueCode || '--')
}

async function handleAction(action: EntryAction): Promise<void> {
  if (!entryId.value) return
  const meta = entryActionMeta[action]
  try {
    await ElMessageBox.confirm(meta.confirm, meta.label, { type: action === 'approve' || action === 'submit' ? 'info' : 'warning' })
  } catch {
    return
  }
  actionLoading.value = true
  try {
    await executeEntryAction(action, entryId.value)
    ElMessage.success(meta.label + '成功')
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    actionLoading.value = false
  }
}

watch(entryId, load, { immediate: true })
dictionary.load().catch(() => undefined)
</script>

<template>
  <section>
    <div class="page-header">
      <div>
        <h1>凭证详情</h1>
        <p>查看凭证头、会计分录及辅助核算信息</p>
      </div>
      <div class="page-header__extra">
        <el-button :icon="ArrowLeft" @click="router.push('/accounting/vouchers')">返回列表</el-button>
        <el-button @click="router.push({ name: 'AuditTrace', params: { entryId } })">全链路追溯</el-button>
        <el-button :icon="Refresh" :loading="detailRequest.loading.value" @click="load">刷新</el-button>
      </div>
    </div>
    <DataState :loading="detailRequest.loading.value && !entry" :error="detailRequest.error.value" :empty="!entry && !detailRequest.loading.value && !detailRequest.error.value" empty-text="未找到凭证" @retry="load">
      <template v-if="entry">
        <el-card class="panel-card" shadow="never" v-loading="actionLoading">
          <div class="voucher-detail-heading">
            <div>
              <span class="voucher-detail-heading__label">凭证号</span>
              <h2>{{ entry.voucherNo || '--' }}</h2>
            </div>
            <StatusTag :status="entry.status" />
          </div>
          <el-descriptions :column="3" border>
            <el-descriptions-item label="凭证日期">{{ formatDate(entry.entryDate) }}</el-descriptions-item>
            <el-descriptions-item label="借方合计"><MoneyText :value="entry.totalDebit" /></el-descriptions-item>
            <el-descriptions-item label="贷方合计"><MoneyText :value="entry.totalCredit" /></el-descriptions-item>
            <el-descriptions-item label="摘要" :span="3">{{ entry.description || '--' }}</el-descriptions-item>
            <el-descriptions-item label="凭证 ID" :span="3"><span class="entry-id">{{ entry.entryId || '--' }}</span></el-descriptions-item>
          </el-descriptions>
          <div v-if="availableEntryActions(entry.status).length" class="voucher-detail-actions">
            <el-button
              v-for="action in availableEntryActions(entry.status)"
              :key="action"
              :type="entryActionMeta[action].danger ? 'danger' : 'primary'"
              :plain="entryActionMeta[action].danger"
              :disabled="actionLoading"
              @click="handleAction(action)"
            >{{ entryActionMeta[action].label }}</el-button>
          </div>
        </el-card>
        <el-card class="panel-card detail-lines-card" shadow="never">
          <template #header><div class="panel-title">会计分录 <small>{{ entry.entries?.length || 0 }} 行</small></div></template>
          <el-table :data="entry.entries ?? []" border stripe>
            <el-table-column label="科目" min-width="180">
              <template #default="{ row }">
                <div class="subject-cell"><strong>{{ row.accountCode || '--' }}</strong><span>{{ row.accountName || '--' }}</span></div>
              </template>
            </el-table-column>
            <el-table-column prop="description" label="摘要" min-width="260" show-overflow-tooltip />
            <el-table-column label="借方金额" min-width="150" align="right">
              <template #default="{ row }"><MoneyText :value="row.debitAmount" /></template>
            </el-table-column>
            <el-table-column label="贷方金额" min-width="150" align="right">
              <template #default="{ row }"><MoneyText :value="row.creditAmount" /></template>
            </el-table-column>
            <el-table-column label="辅助核算" min-width="220">
              <template #default="{ row }">
                <div v-if="row.aux?.length" class="aux-tags">
                  <el-tag v-for="item in row.aux" :key="String(item.dimensionCode) + String(item.valueCode)" size="small" effect="plain">{{ auxName(item.dimensionCode, item.valueCode) }}</el-tag>
                </div>
                <span v-else class="text-muted">--</span>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </template>
    </DataState>
  </section>
</template>
