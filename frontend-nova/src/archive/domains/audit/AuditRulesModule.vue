<script setup lang="ts">
import { computed, onMounted } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditRules } from './api'
import AuditPage from './AuditPage.vue'
import { entityTypeLabel, severityLabel } from './format'
import type { AuditRule } from './types'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const rulesRequest = useRequest(getAuditRules)
const rules = computed(() => rulesRequest.data.value ?? [])
const enabledCount = computed(() => rules.value.filter((rule) => rule.enabled).length)
const highCount = computed(() => rules.value.filter((rule) => rule.severity.toUpperCase() === 'HIGH').length)
const columns: ArchiveRecordColumn<AuditRule>[] = [
  { key: 'ruleName', label: '规则中文名', width: '38%' },
  { key: 'entityType', label: '审计对象', width: '24%' },
  { key: 'severity', label: '严重度', width: '18%' },
  { key: 'enabled', label: '启停状态', width: '20%' },
]

async function load(): Promise<void> {
  await rulesRequest.execute()
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-rules">
    <template #actions><button class="archive-button" type="button" :disabled="rulesRequest.loading.value" @click="load">重新读取 <span>↻</span></button></template>
    <ArchiveDataState
      :loading="rulesRequest.loading.value && !rulesRequest.data.value"
      :error="rulesRequest.error.value"
      :empty="!rules.length && !rulesRequest.loading.value && !rulesRequest.error.value"
      loading-text="正在读取审计规则目录"
      empty-text="当前没有已登记的审计规则"
      @retry="load"
    >
      <ArchiveMetricGrid :columns="3">
        <ArchiveMetric label="规则总数" :value="rules.length" hint="后端规则目录中的全部规则" code="CATALOG" />
        <ArchiveMetric label="已启用规则" :value="enabledCount" :hint="`停用 ${rules.length - enabledCount} 条`" code="ENABLED" tone="success" />
        <ArchiveMetric label="高风险规则" :value="highCount" hint="命中后按高风险异常复核" code="HIGH" :tone="highCount ? 'danger' : 'neutral'" />
      </ArchiveMetricGrid>
      <section class="archive-panel">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">CONTROL CATALOG</span><h2>审计控制规则</h2><p>规则名称、审计对象、严重度与启停状态来自真实规则目录</p></div><span class="archive-eyebrow">{{ rules.length }} CONTROLS</span></header>
        <div class="archive-panel__body">
          <ArchiveRecordTable :rows="rules" :columns="columns" row-key="ruleCode" expandable empty-text="当前没有已登记的审计规则">
            <template #cell-ruleName="{ row }"><strong class="audit-archive-cell-primary">{{ row.ruleName || '未命名审计规则' }}</strong><span class="audit-archive-cell-secondary">{{ row.ruleCode || '未提供规则编码' }}</span></template>
            <template #cell-entityType="{ row }">{{ entityTypeLabel(row.entityType) }}</template>
            <template #cell-severity="{ row }"><ArchiveStatus :status="row.severity" :label="severityLabel(row.severity)" /></template>
            <template #cell-enabled="{ row }"><ArchiveStatus :status="row.enabled ? 'ACTIVE' : 'DISABLED'" :label="row.enabled ? '已启用' : '已停用'" /></template>
            <template #detail="{ row }">
              <p class="audit-archive-full-detail">{{ row.ruleName }}用于检查{{ entityTypeLabel(row.entityType) }}，命中严重度为{{ severityLabel(row.severity) }}，当前{{ row.enabled ? '已启用' : '已停用' }}。</p>
              <ArchiveTechnicalId label="规则编码" :value="row.ruleCode" />
            </template>
          </ArchiveRecordTable>
        </div>
      </section>
    </ArchiveDataState>
  </AuditPage>
</template>
