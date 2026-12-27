<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveRecordTable, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditLogs } from './api'
import AuditPage from './AuditPage.vue'
import AuditPagination from './AuditPagination.vue'
import { entityTypeLabel, formatDateTime, operationLabel } from './format'
import type { AuditLog } from './types'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const logsRequest = useRequest(getAuditLogs)
const logPage = computed(() => logsRequest.data.value)
const page = ref(1)
const size = ref(20)
const columns: ArchiveRecordColumn<AuditLog>[] = [
  { key: 'operation', label: '操作人 / 动作', width: '26%' },
  { key: 'detail', label: '业务摘要', width: '34%' },
  { key: 'entityType', label: '业务对象', width: '20%' },
  { key: 'createTime', label: '操作时间', width: '20%' },
]

async function load(): Promise<void> {
  await logsRequest.execute({ page: page.value, size: size.value })
}

function changePage(nextPage: number, nextSize: number): void {
  page.value = nextPage
  size.value = nextSize
  void load()
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-logs">
    <template #actions><button class="archive-button" type="button" :disabled="logsRequest.loading.value" @click="load">重新读取 <span>↻</span></button></template>
    <section class="archive-panel">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">OPERATION REGISTER</span><h2>真实操作留痕</h2><p>按操作时间倒序阅读凭证、交易及专项业务的操作上下文</p></div><span class="archive-eyebrow">SERVER PAGINATION</span></header>
      <div class="archive-panel__body">
        <ArchiveDataState
          :loading="logsRequest.loading.value && !logPage"
          :error="logsRequest.error.value"
          :empty="!logPage?.items.length && !logsRequest.loading.value && !logsRequest.error.value"
          loading-text="正在读取操作审计日志"
          empty-text="暂无操作审计日志"
          @retry="load"
        >
          <ArchiveRecordTable :rows="logPage?.items ?? []" :columns="columns" row-key="logId" expandable empty-text="当前页没有操作审计日志">
            <template #cell-operation="{ row }"><strong class="audit-archive-cell-primary">{{ row.operator || '未记录操作人' }} · {{ operationLabel(row.operation) }}</strong><span class="audit-archive-cell-secondary">{{ row.operation || '未提供动作编码' }}</span></template>
            <template #cell-detail="{ row }"><span class="audit-archive-cell-primary audit-archive-clamp">{{ row.detail || '该操作没有补充业务摘要' }}</span></template>
            <template #cell-entityType="{ row }"><strong class="audit-archive-cell-primary">{{ entityTypeLabel(row.entityType) }}</strong><span class="audit-archive-cell-secondary">{{ row.entityId || '未提供对象标识' }}</span></template>
            <template #cell-createTime="{ row }">{{ formatDateTime(row.createTime) }}</template>
            <template #detail="{ row }">
              <p class="audit-archive-full-detail">{{ row.detail || '该操作没有补充业务摘要' }}</p>
              <ArchiveDetailGrid :columns="3" :items="[
                { label: '操作人', value: row.operator || '未记录' }, { label: '操作动作', value: operationLabel(row.operation) },
                { label: '操作时间', value: formatDateTime(row.createTime) }, { label: '业务对象', value: entityTypeLabel(row.entityType) },
                { label: '对象标识', value: row.entityId, mono: true }, { label: '日志序号', value: row.logId, mono: true },
              ]" />
              <ArchiveTechnicalId class="audit-archive-technical" label="业务对象标识" :value="row.entityId" />
            </template>
          </ArchiveRecordTable>
          <AuditPagination v-if="logPage" :page="logPage.page" :size="logPage.size" :total="logPage.total" :loading="logsRequest.loading.value" @change="changePage" />
        </ArchiveDataState>
      </div>
    </section>
  </AuditPage>
</template>
