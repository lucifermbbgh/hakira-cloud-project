<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditFindings } from './api'
import AuditPage from './AuditPage.vue'
import { entityTypeLabel, formatDateTime, severityLabel, statusLabel } from './format'
import type { AuditFinding } from './types'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const findingsRequest = useRequest(getAuditFindings)
const findings = computed(() => findingsRequest.data.value ?? [])
const status = ref('')
const limit = ref(100)
const columns: ArchiveRecordColumn<AuditFinding>[] = [
  { key: 'detail', label: '异常说明', width: '31%' },
  { key: 'ruleName', label: '审计规则', width: '19%' },
  { key: 'severity', label: '严重度', width: '10%' },
  { key: 'entityType', label: '审计对象', width: '15%' },
  { key: 'status', label: '复核状态', width: '11%' },
  { key: 'lastSeen', label: '最近命中', width: '14%' },
]

async function load(): Promise<void> {
  await findingsRequest.execute({ status: status.value || undefined, limit: limit.value })
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-findings">
    <template #actions><button class="archive-button" type="button" :disabled="findingsRequest.loading.value" @click="load">重新读取 <span>↻</span></button></template>
    <div class="audit-archive-toolbar" aria-label="异常命中筛选">
      <label class="audit-archive-field">复核状态
        <select v-model="status" aria-label="按复核状态筛选" @change="load">
          <option value="">全部状态</option><option value="OPEN">待处理</option><option value="ACK">已确认</option>
          <option value="FALSE_POSITIVE">误报</option><option value="RESOLVED">已解决</option>
        </select>
      </label>
      <label class="audit-archive-field">读取上限
        <select v-model.number="limit" aria-label="异常命中读取上限" @change="load">
          <option :value="50">最近 50 条</option><option :value="100">最近 100 条</option><option :value="200">最近 200 条</option>
        </select>
      </label>
      <p class="audit-archive-note">当前显示最近 {{ findings.length }} 条。该接口只支持状态筛选和限量查询，不提供服务端分页。</p>
    </div>
    <section class="archive-panel">
      <header class="archive-panel__header"><div><span class="archive-eyebrow">FINDING REGISTER</span><h2>异常说明与复核档案</h2><p>展开记录可查看完整异常、首次命中和复核说明</p></div><ArchiveStatus v-if="status" :status="status" :label="statusLabel(status)" /></header>
      <div class="archive-panel__body">
        <ArchiveDataState
          :loading="findingsRequest.loading.value && !findingsRequest.data.value"
          :error="findingsRequest.error.value"
          :empty="!findings.length && !findingsRequest.loading.value && !findingsRequest.error.value"
          loading-text="正在读取真实异常命中"
          empty-text="当前筛选条件下没有审计异常"
          @retry="load"
        >
          <ArchiveRecordTable :rows="findings" :columns="columns" row-key="findingId" expandable empty-text="当前筛选条件下没有审计异常">
            <template #cell-detail="{ row }"><strong class="audit-archive-cell-primary audit-archive-clamp">{{ row.detail || '规则命中但未提供异常说明' }}</strong></template>
            <template #cell-ruleName="{ row }"><strong class="audit-archive-cell-primary">{{ row.ruleName || '未命名审计规则' }}</strong><span class="audit-archive-cell-secondary">{{ row.ruleCode || '未提供规则编码' }}</span></template>
            <template #cell-severity="{ row }"><ArchiveStatus :status="row.severity" :label="severityLabel(row.severity)" /></template>
            <template #cell-entityType="{ row }"><strong class="audit-archive-cell-primary">{{ entityTypeLabel(row.entityType) }}</strong><span class="audit-archive-cell-secondary">{{ row.entityId || '未提供对象标识' }}</span></template>
            <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="statusLabel(row.status)" /></template>
            <template #cell-lastSeen="{ row }">{{ formatDateTime(row.lastSeen) }}</template>
            <template #detail="{ row }">
              <p class="audit-archive-full-detail">{{ row.detail || '规则命中但未提供异常说明' }}</p>
              <ArchiveDetailGrid :columns="3" :items="[
                { label: '审计规则', value: row.ruleName }, { label: '审计对象', value: entityTypeLabel(row.entityType) },
                { label: '复核状态', value: statusLabel(row.status) }, { label: '首次命中', value: formatDateTime(row.firstSeen) },
                { label: '最近命中', value: formatDateTime(row.lastSeen) }, { label: '复核人', value: row.ackBy || '尚未复核' },
                { label: '复核时间', value: formatDateTime(row.ackTime) }, { label: '复核说明', value: row.ackNote || '无' },
                { label: '严重度', value: severityLabel(row.severity) },
              ]" />
              <div class="audit-finding-ids"><ArchiveTechnicalId label="命中标识" :value="row.findingId" /><ArchiveTechnicalId label="对象标识" :value="row.entityId" /></div>
            </template>
          </ArchiveRecordTable>
        </ArchiveDataState>
      </div>
    </section>
  </AuditPage>
</template>

<style scoped>
.audit-finding-ids { display: flex; flex-wrap: wrap; margin-top: 14px; gap: 12px 22px; }
</style>
