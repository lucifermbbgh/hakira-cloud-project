<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditLogs, getAuditTrace } from './api'
import AuditPage from './AuditPage.vue'
import { directionLabel, formatAmount, formatDate, formatDateTime, formatNumber, isVoucherLog, operationLabel, statusLabel, voucherNumberFromLog } from './format'
import type { AuditLog, AuditTraceLine, AuditTraceMovement } from './types'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const contextRequest = useRequest(() => getAuditLogs({ page: 1, size: 100 }))
const traceRequest = useRequest(getAuditTrace)
const selectedEntryId = ref('')
const trace = computed(() => traceRequest.data.value)
const candidates = computed(() => {
  const unique = new Map<string, AuditLog>()
  for (const log of contextRequest.data.value?.items ?? []) {
    if (isVoucherLog(log) && !unique.has(log.entityId)) unique.set(log.entityId, log)
  }
  return [...unique.values()]
})
const selectedLog = computed(() => candidates.value.find((log) => log.entityId === selectedEntryId.value))
const lineColumns: ArchiveRecordColumn<AuditTraceLine>[] = [
  { key: 'subjectName', label: '会计科目', width: '34%' },
  { key: 'debitAmount', label: '借方金额（元）', align: 'right', width: '20%' },
  { key: 'creditAmount', label: '贷方金额（元）', align: 'right', width: '20%' },
  { key: 'aux', label: '辅助核算', width: '26%' },
]
const movementColumns: ArchiveRecordColumn<AuditTraceMovement>[] = [
  { key: 'itemName', label: '物料 / 标的', width: '42%' },
  { key: 'direction', label: '流动方向', width: '24%' },
  { key: 'quantity', label: '数量', align: 'right', width: '34%' },
]

function selectCandidate(log: AuditLog): void {
  selectedEntryId.value = log.entityId
  traceRequest.reset()
  void traceRequest.execute(log.entityId)
}

async function refresh(): Promise<void> {
  const tasks: Promise<unknown>[] = [contextRequest.execute()]
  if (selectedEntryId.value) tasks.push(traceRequest.execute(selectedEntryId.value))
  await Promise.all(tasks)
}

onMounted(() => { void contextRequest.execute() })
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-trace">
    <template #actions><button class="archive-button" type="button" :disabled="contextRequest.loading.value || traceRequest.loading.value" @click="refresh">重新读取 <span>↻</span></button></template>
    <p class="audit-archive-note">凭证候选来自最近 100 条真实操作审计日志，并按凭证保留最近一次操作；该候选列表是限量上下文，不是伪造分页。</p>
    <div class="audit-trace-layout">
      <aside class="archive-panel audit-trace-context">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">VOUCHER CONTEXT</span><h2>选择真实凭证</h2><p>按操作人、动作和凭证摘要辨认</p></div><span class="archive-eyebrow">{{ candidates.length }} 张</span></header>
        <div class="archive-panel__body">
          <ArchiveDataState
            :loading="contextRequest.loading.value && !contextRequest.data.value"
            :error="contextRequest.error.value"
            :empty="!candidates.length && !contextRequest.loading.value && !contextRequest.error.value"
            loading-text="正在寻找真实凭证上下文"
            empty-text="最近 100 条操作日志中没有可追溯的会计凭证"
            @retry="contextRequest.execute"
          >
            <div class="audit-trace-candidates">
              <article v-for="log in candidates" :key="log.entityId" :class="{ 'is-selected': selectedEntryId === log.entityId }">
                <button data-testid="trace-candidate" type="button" :aria-pressed="selectedEntryId === log.entityId" @click="selectCandidate(log)">
                  <span class="archive-eyebrow">{{ formatDateTime(log.createTime) }}</span>
                  <strong>{{ voucherNumberFromLog(log.detail) ? `凭证 ${voucherNumberFromLog(log.detail)}` : operationLabel(log.operation) }}</strong>
                  <span>{{ log.operator || '未记录操作人' }} · {{ operationLabel(log.operation) }}</span>
                  <p>{{ log.detail || '该凭证操作没有补充摘要' }}</p>
                </button>
                <ArchiveTechnicalId label="凭证标识" :value="log.entityId" />
              </article>
            </div>
          </ArchiveDataState>
        </div>
      </aside>

      <div class="audit-trace-result">
        <ArchiveDataState v-if="!selectedEntryId" empty empty-text="请先从左侧选择一张真实凭证，再阅读凭证摘要、会计分录、辅助核算与关联库存流水。" />
        <ArchiveDataState
          v-else
          :loading="traceRequest.loading.value && !trace"
          :error="traceRequest.error.value"
          :empty="!trace && !traceRequest.loading.value && !traceRequest.error.value"
          loading-text="正在拼接凭证完整追溯链路"
          empty-text="所选凭证没有返回追溯信息"
          @retry="traceRequest.execute(selectedEntryId)"
        >
          <template v-if="trace">
            <section class="archive-panel audit-voucher-summary">
              <header class="archive-panel__header">
                <div><span class="archive-eyebrow">VOUCHER SUMMARY</span><h2>{{ trace.voucherNo ? `凭证 ${trace.voucherNo}` : trace.description || '凭证摘要' }}</h2><p>{{ trace.description || '该凭证未填写业务摘要' }}</p></div>
                <ArchiveStatus :status="trace.status" :label="statusLabel(trace.status)" />
              </header>
              <div class="archive-panel__body">
                <ArchiveMetricGrid :columns="3">
                  <ArchiveMetric label="凭证日期" :value="formatDate(trace.entryDate)" hint="会计凭证所属业务日期" code="DATE" />
                  <ArchiveMetric label="借方合计（元）" :value="formatAmount(trace.totalDebit)" hint="凭证全部借方分录合计" code="DEBIT" />
                  <ArchiveMetric label="贷方合计（元）" :value="formatAmount(trace.totalCredit)" hint="凭证全部贷方分录合计" code="CREDIT" />
                </ArchiveMetricGrid>
                <div class="audit-voucher-context">
                  <ArchiveDetailGrid :columns="2" :items="[
                    { label: '凭证摘要', value: trace.description || '未填写' },
                    { label: '最近审计上下文', value: selectedLog ? `${selectedLog.operator} · ${operationLabel(selectedLog.operation)}` : '当前凭证追溯' },
                  ]" />
                  <ArchiveTechnicalId class="audit-archive-technical" label="凭证标识" :value="trace.entryId" />
                </div>
              </div>
            </section>

            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">02 / JOURNAL LINES</span><h2>会计分录与辅助核算</h2><p>按真实分录展示科目中文名、借贷金额和辅助维度</p></div><span class="archive-eyebrow">{{ trace.lines.length }} 行</span></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="!trace.lines.length" empty-text="该凭证没有返回会计分录">
                  <ArchiveRecordTable :rows="trace.lines" :columns="lineColumns" row-key="lineId" expandable empty-text="该凭证没有会计分录">
                    <template #cell-subjectName="{ row }"><strong class="audit-archive-cell-primary">{{ row.subjectName || '未命名会计科目' }}</strong><span class="audit-archive-cell-secondary">科目编码 {{ row.subjectCode || '--' }}</span></template>
                    <template #cell-debitAmount="{ row }">{{ formatAmount(row.debitAmount) }}</template>
                    <template #cell-creditAmount="{ row }">{{ formatAmount(row.creditAmount) }}</template>
                    <template #cell-aux="{ row }">
                      <div v-if="row.aux.length" class="audit-aux-list"><span v-for="item in row.aux" :key="`${item.dimensionCode}-${item.valueCode}`"><small>辅助维度</small>{{ item.dimensionCode || '--' }}<small>核算值</small>{{ item.valueCode || '--' }}</span></div>
                      <span v-else class="audit-archive-cell-secondary">无辅助核算</span>
                    </template>
                    <template #detail="{ row }">
                      <ArchiveDetailGrid :columns="3" :items="[
                        { label: '科目名称', value: row.subjectName }, { label: '科目编码', value: row.subjectCode, mono: true },
                        { label: '分录行号', value: row.lineId, mono: true }, { label: '借方金额（元）', value: formatAmount(row.debitAmount) },
                        { label: '贷方金额（元）', value: formatAmount(row.creditAmount) },
                        { label: '辅助核算项数', value: `${row.aux.length} 项` },
                      ]" />
                    </template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>

            <section class="archive-panel">
              <header class="archive-panel__header"><div><span class="archive-eyebrow">03 / INVENTORY MOVEMENTS</span><h2>关联库存流水</h2><p>由凭证号关联的真实库存移动</p></div><span class="archive-eyebrow">{{ trace.movements.length }} 条</span></header>
              <div class="archive-panel__body">
                <ArchiveDataState :empty="!trace.movements.length" empty-text="该凭证没有关联库存流水">
                  <ArchiveRecordTable :rows="trace.movements" :columns="movementColumns" row-key="movementId" expandable empty-text="该凭证没有关联库存流水">
                    <template #cell-itemName="{ row }"><strong class="audit-archive-cell-primary">{{ row.itemName || '未命名物料' }}</strong><span class="audit-archive-cell-secondary">物料编码 {{ row.itemCode || '--' }}</span></template>
                    <template #cell-direction="{ row }"><ArchiveStatus :status="row.direction" :label="directionLabel(row.direction)" /></template>
                    <template #cell-quantity="{ row }">{{ formatNumber(row.quantity === null ? null : Number(row.quantity), 4) }}</template>
                    <template #detail="{ row }">
                      <ArchiveDetailGrid :columns="2" :items="[
                        { label: '物料名称', value: row.itemName }, { label: '物料编码', value: row.itemCode, mono: true },
                        { label: '流动方向', value: directionLabel(row.direction) }, { label: '数量', value: formatNumber(row.quantity === null ? null : Number(row.quantity), 4) },
                      ]" />
                      <ArchiveTechnicalId class="audit-archive-technical" label="库存流水标识" :value="row.movementId" />
                    </template>
                  </ArchiveRecordTable>
                </ArchiveDataState>
              </div>
            </section>
          </template>
        </ArchiveDataState>
      </div>
    </div>
  </AuditPage>
</template>

<style scoped>
.audit-trace-layout { display: grid; grid-template-columns: minmax(270px, 320px) minmax(0, 1fr); align-items: start; gap: 22px; }
.audit-trace-context { position: sticky; top: 0; }
.audit-trace-candidates { display: flex; flex-direction: column; gap: 10px; }
.audit-trace-candidates > article { padding: 14px; background: rgba(255,255,255,.2); border: 1px solid var(--archive-line); }
.audit-trace-candidates > article:hover, .audit-trace-candidates > article.is-selected { background: rgba(165,111,53,.07); border-color: var(--archive-accent); }
.audit-trace-candidates > article > button { display: flex; align-items: flex-start; flex-direction: column; width: 100%; margin: 0 0 9px; padding: 0; color: var(--archive-ink); background: transparent; border: 0; cursor: pointer; text-align: left; gap: 7px; }
.audit-trace-candidates strong { font-size: 13px; font-weight: 500; line-height: 1.55; }
.audit-trace-candidates > article > button > span:not(.archive-eyebrow) { color: var(--archive-muted); font-size: 10px; }
.audit-trace-candidates p { display: -webkit-box; margin: 0; overflow: hidden; color: var(--archive-muted); font-size: 10px; line-height: 1.65; -webkit-box-orient: vertical; -webkit-line-clamp: 2; }
.audit-trace-result { display: flex; min-width: 0; flex-direction: column; gap: 22px; }
.audit-voucher-context { margin-top: 18px; }
.audit-aux-list { display: flex; flex-direction: column; gap: 7px; }
.audit-aux-list > span { display: grid; grid-template-columns: auto 1fr; color: var(--archive-ink); font-family: var(--archive-mono); font-size: 9px; gap: 2px 7px; }
.audit-aux-list small { color: var(--archive-muted); font-size: 8px; }
@media (max-width: 980px) { .audit-trace-layout { grid-template-columns: 1fr; } .audit-trace-context { position: static; } }
@media (min-width: 1440px) { .audit-trace-layout { grid-template-columns: 340px minmax(0, 1fr); } }
</style>
