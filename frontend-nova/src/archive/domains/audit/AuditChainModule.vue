<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import type { ArchiveRecordColumn } from '@/archive/contracts'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveRecordTable, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getChainBlocks, getChainReconciles, verifyChain } from './api'
import AuditPage from './AuditPage.vue'
import AuditPagination from './AuditPagination.vue'
import { anchorTypeLabel, entityTypeLabel, formatAnchorNote, formatDateTime, formatPeriod, issueLabel, statusLabel } from './format'
import type { ChainBlock, ChainReconcile } from './types'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const page = ref(1)
const size = ref(20)
const chainRequest = useRequest(async () => {
  const [verification, blocks, reconciles] = await Promise.all([
    verifyChain(), getChainBlocks({ page: page.value, size: size.value }), getChainReconciles(50),
  ])
  return { verification, blocks, reconciles }
})
const data = computed(() => chainRequest.data.value)
const blockColumns: ArchiveRecordColumn<ChainBlock>[] = [
  { key: 'period', label: '区块期间', width: '25%' },
  { key: 'anchorType', label: '存证内容', width: '23%' },
  { key: 'itemCount', label: '记录数', align: 'right', width: '14%' },
  { key: 'createdAt', label: '出块时间', width: '25%' },
  { key: 'height', label: '链上顺序', align: 'right', width: '13%' },
]
const reconcileColumns: ArchiveRecordColumn<ChainReconcile>[] = [
  { key: 'runTime', label: '对账时间', width: '20%' },
  { key: 'status', label: '对账结论', width: '13%' },
  { key: 'chainValid', label: '哈希链完整性', width: '15%' },
  { key: 'matchedVouchers', label: '凭证匹配', width: '17%' },
  { key: 'unanchoredVouchers', label: '未存证凭证', align: 'right', width: '13%' },
  { key: 'detail', label: '对账说明', width: '22%' },
]

async function load(): Promise<void> {
  await chainRequest.execute()
}

function changeBlockPage(nextPage: number, nextSize: number): void {
  page.value = nextPage
  size.value = nextSize
  void load()
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-chain">
    <template #actions><button class="archive-button" type="button" :disabled="chainRequest.loading.value" @click="load">重新校验与读取 <span>↻</span></button></template>
    <ArchiveDataState
      :loading="chainRequest.loading.value && !data"
      :error="chainRequest.error.value"
      :empty="!data && !chainRequest.loading.value && !chainRequest.error.value"
      loading-text="正在重算哈希链并读取存证档案"
      empty-text="当前没有可用的存证校验数据"
      @retry="load"
    >
      <template v-if="data">
        <section class="audit-chain-verdict" :class="data.verification.valid ? 'is-valid' : 'is-invalid'" role="status">
          <div><span class="archive-eyebrow">INTEGRITY VERDICT</span><h2>{{ data.verification.valid ? '完整性校验通过' : '完整性校验未通过' }}</h2><p>{{ data.verification.valid ? '哈希链完整，已存证数据与当前账簿重算结果一致。' : '哈希链或数据重算存在异常，请阅读下方问题说明。' }}</p></div>
          <ArchiveStatus :status="data.verification.valid ? 'PASS' : 'FAIL'" :label="data.verification.valid ? '通过' : '未通过'" />
          <span>校验时间 {{ formatDateTime(data.verification.checkedAt) }}</span>
        </section>

        <ArchiveMetricGrid :columns="4">
          <ArchiveMetric label="完整性是否通过" :value="data.verification.valid ? '通过' : '未通过'" :hint="`哈希链结构：${data.verification.chainValid ? '完整' : '异常'}`" code="VALID" :tone="data.verification.valid ? 'success' : 'danger'" />
          <ArchiveMetric label="凭证匹配" :value="`${data.verification.matchedVouchers} / ${data.verification.voucherRecords}`" :hint="`不一致 ${data.verification.mismatchedVouchers} 张`" code="VOUCHERS" :tone="data.verification.mismatchedVouchers ? 'danger' : 'success'" />
          <ArchiveMetric label="未存证数量" :value="(data.verification.unanchoredVouchers + data.verification.unanchoredAuditEvents).toLocaleString('zh-CN')" :hint="`凭证 ${data.verification.unanchoredVouchers} 张 · 审计事件 ${data.verification.unanchoredAuditEvents} 条`" code="UNANCHORED" :tone="data.verification.unanchoredVouchers + data.verification.unanchoredAuditEvents ? 'warning' : 'success'" />
          <ArchiveMetric label="区块期间匹配" :value="`${data.verification.matchedPeriods} / ${data.verification.periodRecords}`" :hint="`当前状态已存证 ${data.verification.periodsAnchoredCurrent} 个 · 不一致 ${data.verification.mismatchedPeriods} 个`" code="PERIODS" :tone="data.verification.mismatchedPeriods ? 'danger' : 'info'" />
        </ArchiveMetricGrid>

        <div class="audit-archive-section-grid">
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">HASH RECONCILIATION</span><h2>存证与账簿匹配摘要</h2></div></header>
            <div class="archive-panel__body"><ArchiveDetailGrid :columns="2" :items="[
              { label: '区块 / 存证记录', value: `${data.verification.blockCount} 个 / ${data.verification.recordCount} 条` },
              { label: '哈希链结构', value: data.verification.chainValid ? '完整' : '异常' },
              { label: '审计事件匹配', value: `${data.verification.matchedAudit} / ${data.verification.auditRecords}` },
              { label: '审计事件不一致', value: `${data.verification.mismatchedAudit} 条` },
              { label: '期间快照记录', value: `${data.verification.periodRecords} 个` },
              { label: '期间快照不一致', value: `${data.verification.mismatchedPeriods} 个` },
            ]" /></div>
          </section>
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">UNANCHORED PERIODS</span><h2>尚未存证的区块期间</h2></div><span class="archive-eyebrow">{{ data.verification.unanchoredPeriods.length }} 个</span></header>
            <div class="archive-panel__body">
              <ul v-if="data.verification.unanchoredPeriods.length" class="audit-archive-list"><li v-for="period in data.verification.unanchoredPeriods" :key="period"><div><strong>{{ formatPeriod(period) }}</strong><small>当前期间状态尚未形成对应存证快照</small></div><ArchiveStatus status="PENDING" label="未存证" /></li></ul>
              <p v-else class="audit-archive-empty">当前期间状态均已有存证快照</p>
            </div>
          </section>
        </div>

        <section v-if="data.verification.issues.length" class="archive-panel audit-chain-issues">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">INTEGRITY ISSUES</span><h2>异常说明</h2><p>每条问题以业务说明为主，哈希值放在技术详情中</p></div><ArchiveStatus status="FAIL" :label="`${data.verification.issues.length} 项问题`" /></header>
          <div class="archive-panel__body audit-chain-issue-list">
            <article v-for="(issue, index) in data.verification.issues" :key="`${issue.type}-${issue.blockHeight}-${issue.bizKey}-${index}`">
              <div><span class="archive-eyebrow">{{ issueLabel(issue.type) }}</span><h3>{{ issue.message || '存证校验发现异常，请核对业务对象与当前账簿。' }}</h3></div>
              <ArchiveDetailGrid :columns="3" :items="[
                { label: '问题类型', value: issueLabel(issue.type) }, { label: '记录类型', value: entityTypeLabel(issue.recordType) },
                { label: '相关区块', value: issue.blockHeight ? `第 ${issue.blockHeight} 区块` : '不限定区块' },
              ]" />
              <details class="audit-archive-detail-section"><summary>技术校验详情</summary><ArchiveDetailGrid :columns="1" :items="[
                { label: '业务键', value: issue.bizKey, copy: true, mono: true },
                { label: '存证哈希 / 期望值', value: issue.anchoredHash, copy: true, mono: true },
                { label: '当前重算值 / 实际值', value: issue.currentHash, copy: true, mono: true },
              ]" /></details>
            </article>
          </div>
        </section>
        <section v-else class="archive-panel audit-chain-no-issues"><ArchiveStatus status="PASS" label="无异常说明" /><strong>本次校验没有发现哈希不一致或链结构损坏</strong></section>

        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">BLOCK ARCHIVE</span><h2>区块期间与存证内容</h2><p>区块哈希、前驱哈希和 Merkle 根可在展开的技术详情中核对</p></div><span class="archive-eyebrow">{{ data.blocks.total }} BLOCKS</span></header>
          <div class="archive-panel__body">
            <ArchiveDataState :empty="!data.blocks.items.length" empty-text="当前没有存证区块">
              <ArchiveRecordTable :rows="data.blocks.items" :columns="blockColumns" row-key="height" expandable empty-text="当前页没有存证区块">
                <template #cell-period="{ row }"><strong class="audit-archive-cell-primary">{{ formatPeriod(row.period) }}</strong><span class="audit-archive-cell-secondary">{{ formatAnchorNote(row.note) }}</span></template>
                <template #cell-anchorType="{ row }">{{ anchorTypeLabel(row.anchorType) }}</template>
                <template #cell-itemCount="{ row }">{{ row.itemCount.toLocaleString('zh-CN') }} 条</template>
                <template #cell-createdAt="{ row }">{{ formatDateTime(row.createdAt) }}</template>
                <template #cell-height="{ row }">第 {{ row.height }} 区块</template>
                <template #detail="{ row }">
                  <p class="audit-archive-full-detail">{{ formatPeriod(row.period) }}形成{{ anchorTypeLabel(row.anchorType) }}，包含 {{ row.itemCount }} 条记录；{{ formatAnchorNote(row.note) }}。</p>
                  <ArchiveDetailGrid :columns="1" :items="[
                    { label: '区块哈希', value: row.blockHash, copy: true, mono: true },
                    { label: '前驱区块哈希', value: row.prevHash, copy: true, mono: true },
                    { label: 'Merkle 根', value: row.merkleRoot, copy: true, mono: true },
                  ]" />
                </template>
              </ArchiveRecordTable>
            </ArchiveDataState>
            <AuditPagination :page="data.blocks.page" :size="data.blocks.size" :total="data.blocks.total" :loading="chainRequest.loading.value" :sizes="[10, 20, 50, 100]" @change="changeBlockPage" />
          </div>
        </section>

        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">RECONCILE HISTORY</span><h2>链上 / 链下对账历史</h2><p>最近 {{ data.reconciles.length }} 条，接口限量 50 条，不提供服务端分页</p></div></header>
          <div class="archive-panel__body">
            <ArchiveDataState :empty="!data.reconciles.length" empty-text="暂无链上链下对账历史">
              <ArchiveRecordTable :rows="data.reconciles" :columns="reconcileColumns" row-key="runId" expandable empty-text="暂无链上链下对账历史">
                <template #cell-runTime="{ row }">{{ formatDateTime(row.runTime) }}</template>
                <template #cell-status="{ row }"><ArchiveStatus :status="row.status" :label="statusLabel(row.status)" /></template>
                <template #cell-chainValid="{ row }"><ArchiveStatus :status="row.chainValid ? 'PASS' : 'FAIL'" :label="row.chainValid ? '完整' : '异常'" /></template>
                <template #cell-matchedVouchers="{ row }"><strong class="audit-archive-cell-primary">{{ row.matchedVouchers }} / {{ row.anchoredVouchers }}</strong><span class="audit-archive-cell-secondary">不一致 {{ row.mismatchedVouchers }} 张</span></template>
                <template #cell-unanchoredVouchers="{ row }">{{ row.unanchoredVouchers }} 张</template>
                <template #cell-detail="{ row }"><span class="audit-archive-cell-primary audit-archive-clamp">{{ row.detail || '没有附加对账说明' }}</span></template>
                <template #detail="{ row }">
                  <p class="audit-archive-full-detail">{{ row.detail || '没有附加对账说明' }}</p>
                  <ArchiveDetailGrid :columns="3" :items="[
                    { label: '对账结论', value: statusLabel(row.status) }, { label: '哈希链完整性', value: row.chainValid ? '完整' : '异常' },
                    { label: '区块 / 记录', value: `${row.blockCount} 个 / ${row.recordCount} 条` },
                    { label: '凭证匹配', value: `${row.matchedVouchers} / ${row.anchoredVouchers}` },
                    { label: '凭证不一致', value: `${row.mismatchedVouchers} 张` }, { label: '未存证凭证', value: `${row.unanchoredVouchers} 张` },
                  ]" />
                  <ArchiveTechnicalId class="audit-archive-technical" label="对账批次标识" :value="row.runId" />
                </template>
              </ArchiveRecordTable>
            </ArchiveDataState>
          </div>
        </section>
      </template>
    </ArchiveDataState>
  </AuditPage>
</template>

<style scoped>
.audit-chain-verdict { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; padding: 22px; border: 1px solid; gap: 10px 20px; }
.audit-chain-verdict.is-valid { background: rgba(70,106,85,.06); border-color: rgba(70,106,85,.28); }
.audit-chain-verdict.is-invalid { background: rgba(138,68,55,.06); border-color: rgba(138,68,55,.3); }
.audit-chain-verdict h2 { margin: 7px 0; font-size: 23px; font-weight: 400; }
.audit-chain-verdict p { margin: 0; color: var(--archive-muted); font-size: 11px; line-height: 1.7; }
.audit-chain-verdict > span:last-child { grid-column: 1 / -1; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 9px; }
.audit-chain-no-issues { display: flex; align-items: center; padding: 18px 20px; gap: 16px; }
.audit-chain-no-issues strong { font-size: 11px; font-weight: 400; }
.audit-chain-issue-list { display: flex; flex-direction: column; gap: 16px; }
.audit-chain-issue-list article { padding: 18px; background: rgba(138,68,55,.035); border: 1px solid rgba(138,68,55,.22); }
.audit-chain-issue-list h3 { margin: 7px 0 16px; font-size: 14px; font-weight: 500; line-height: 1.65; }
@media (max-width: 620px) { .audit-chain-verdict { grid-template-columns: 1fr; } .audit-chain-verdict > span:last-child { grid-column: auto; } }
</style>
