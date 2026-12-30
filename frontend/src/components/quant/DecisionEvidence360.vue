<script setup lang="ts">
import { computed, watch } from 'vue'

import { getQuantDecision360 } from '@/api/quant'
import type { Decision360 } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import DecisionSnapshotEvidence from '@/components/quant/DecisionSnapshotEvidence.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ decisionId: string }>()
const state = useRequest(getQuantDecision360)
watch(() => props.decisionId, (id) => {
  state.reset()
  if (id) void state.execute(id)
}, { immediate: true })
const data = computed<Decision360 | undefined>(() => state.data.value)
const blockers = computed(() => data.value?.precheck.blockers ?? [])
const warnings = computed(() => data.value?.precheck.warnings ?? [])
const missing = computed(() => data.value?.missing ?? [])
const timeline = computed(() => data.value?.timeline ?? [])
const vouchers = computed(() => data.value?.execution.vouchers ?? [])
const voucherGaps = computed(() => data.value?.execution.voucherGaps ?? [])
const legacyStrategyCount = computed(() => data.value?.legacyCompat?.strategyMatchedOrderCount ?? 0)
const primaryBlocker = computed(() => {
  const code = data.value?.precheck.primaryBlocker
  return blockers.value.find((item) => item.code === code) ?? blockers.value[0] ?? null
})
const snapshotHash = computed(() => data.value?.decisionDoc.snapshot?.contentHash ?? '')
const missingLabels: Record<string, string> = { snapshot: '决策快照', memo: '决策说明书', review: '复盘' }
const stateLabels: Record<string, string> = { NOT_READY: '证据未就绪', READY: '可复盘', REVIEWED: '已复盘', LEGACY_READ_ONLY: '历史只读' }
function stateLabel(value?: string): string { return value ? stateLabels[value] ?? value : '未知' }
function stateTag(value?: string): 'success' | 'warning' | 'info' { return value === 'READY' || value === 'REVIEWED' ? 'success' : value === 'LEGACY_READ_ONLY' ? 'info' : 'warning' }
function reasonLabel(value?: string): string {
  const labels: Record<string, string> = { NOT_RECORDED: '尚未记录', NOT_YET: '尚未生成', LEGACY_UNFROZEN: '旧数据未冻结快照' }
  return value ? labels[value] ?? value : '未知'
}
function boolLabel(value: boolean | undefined): string { return value ? '是' : '否' }
</script>

<template>
  <DataState :loading="state.loading.value && !data" :error="state.error.value" :empty="!data && !state.loading.value" empty-text="暂无证据 360" @retry="data || !props.decisionId ? undefined : state.execute(props.decisionId)">
    <section v-if="data" class="evidence360" data-testid="decision-evidence-360">
      <div class="evidence360__head">
        <div>
          <h4>决策证据 360</h4>
          <span class="evidence360__sub">只读聚合 · 生成于 {{ formatDateTime(data.generatedAt) }}</span>
        </div>
        <div class="evidence360__tags">
          <el-tag v-if="data.decision?.source" type="info" effect="plain">{{ data.decision.source }}</el-tag>
          <el-tag v-if="data.decision?.status === 'DRAFT'" type="warning" effect="plain">DRAFT 未确认</el-tag>
          <el-tag v-if="data.decision?.backfill || data.decisionDoc.snapshot?.captureStage === 'BACKFILL'" type="warning" effect="plain">BACKFILL 历史回补</el-tag>
          <el-tag :type="stateTag(data.precheck.state)" effect="light">{{ stateLabel(data.precheck.state) }}</el-tag>
          <el-tag :type="data.formalEligible ? 'success' : 'info'" effect="plain">{{ data.formalEligible ? '正式前瞻样本' : '非正式 / 仅研究' }}</el-tag>
          <el-tag v-if="data.legacy" type="warning" effect="plain">历史 legacy 数据</el-tag>
        </div>
      </div>

      <el-alert v-if="data.feedbackUse" :title="data.feedbackUse.stateText" :description="data.feedbackUse.reason" type="warning" :closable="false" show-icon class="evidence360__feedback" data-testid="decision-360-feedback-use" />

      <el-alert v-if="primaryBlocker" :title="primaryBlocker.message" :type="stateTag(data.precheck.state) === 'success' ? 'success' : 'warning'" :closable="false" show-icon>
        <div class="evidence360__next">
          阻塞码 <code>{{ primaryBlocker.code }}</code>
          <template v-if="primaryBlocker.nextStep"> · 下一步：{{ primaryBlocker.nextStep }}</template>
        </div>
      </el-alert>
      <el-alert v-else-if="data.precheck.state === 'READY'" title="证据链已就绪，可按规则生成复盘" type="success" :closable="false" show-icon />

      <div class="evidence360__metrics">
        <div class="evidence360__metric"><span>计划数量</span><strong>{{ data.precheck.counts?.plannedQty ?? '--' }}</strong></div>
        <div class="evidence360__metric"><span>关联委托</span><strong>{{ data.precheck.counts?.linkedOrderCount ?? 0 }}</strong></div>
        <div class="evidence360__metric"><span>关联成交</span><strong>{{ data.precheck.counts?.linkedFillCount ?? 0 }}</strong></div>
        <div class="evidence360__metric"><span>凭证</span><strong>{{ vouchers.length }}</strong></div>
        <div class="evidence360__metric"><span>凭证缺口</span><strong>{{ voucherGaps.length }}</strong></div>
        <div class="evidence360__metric"><span>复盘</span><strong>{{ data.precheck.reviewCount ?? 0 }}</strong></div>
      </div>

      <el-descriptions :column="3" border size="small">
        <el-descriptions-item label="显式执行关联">{{ data.execution.linked ? '已关联' : '未关联' }}</el-descriptions-item>
        <el-descriptions-item label="执行窗口">
          {{ data.precheck.executionWindow?.decisionDate ?? '--' }} → {{ data.precheck.executionWindow?.nextTradingDate ?? '--' }}
          <el-tag size="small" :type="data.precheck.executionWindow?.passed ? 'success' : 'info'">{{ data.precheck.executionWindow?.passed ? '已过' : '未到' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="正式前瞻资格">{{ boolLabel(data.formalEligible) }}</el-descriptions-item>
        <el-descriptions-item label="决策快照">
          <template v-if="snapshotHash"><code>{{ snapshotHash.slice(0, 16) }}…</code> · {{ data.decisionDoc.snapshot?.captureStage ?? '--' }}</template>
          <template v-else>未生成</template>
        </el-descriptions-item>
        <el-descriptions-item label="快照冻结 / 说明书冻结">{{ boolLabel(data.decisionDoc.completeness?.frozen) }} / {{ boolLabel(data.decisionDoc.completeness?.memoFrozen) }}</el-descriptions-item>
        <el-descriptions-item label="买入 / 卖出 / 未平仓">{{ data.precheck.counts?.buyQty ?? '--' }} / {{ data.precheck.counts?.sellQty ?? '--' }} / {{ data.precheck.counts?.openQty ?? '--' }}</el-descriptions-item>
      </el-descriptions>

      <DecisionSnapshotEvidence :data="data" />

      <el-alert v-if="data.legacyCompat?.notice" :title="data.legacyCompat.notice" type="info" :closable="false">
        <div v-if="legacyStrategyCount" class="evidence360__next">历史 strategy 命中 {{ legacyStrategyCount }} 笔，仅作历史线索，不计入显式执行证据。</div>
      </el-alert>
      <div v-if="blockers.length > 1" class="evidence360__list">
        <h5>全部阻塞</h5>
        <ul>
          <li v-for="item in blockers.slice(1)" :key="item.code"><code>{{ item.code }}</code> {{ item.message }}<span v-if="item.nextStep"> — {{ item.nextStep }}</span></li>
        </ul>
      </div>
      <div class="evidence360__cols">
        <div class="evidence360__list">
          <h5>缺失项</h5>
          <ul v-if="missing.length">
            <li v-for="item in missing" :key="item.field">{{ missingLabels[item.field] ?? item.field }}：{{ reasonLabel(item.reason) }}</li>
          </ul>
          <span v-else class="text-muted">无</span>
        </div>
        <div class="evidence360__list">
          <h5>时间线</h5>
          <ul v-if="timeline.length">
            <li v-for="(item, index) in timeline" :key="index"><time>{{ formatDateTime(item.at) }}</time> · {{ item.title ?? item.type }}<span v-if="item.actor"> · {{ item.actor }}</span></li>
          </ul>
          <span v-else class="text-muted">无</span>
        </div>
      </div>
      <div v-if="warnings.length" class="evidence360__list">
        <h5>提示</h5>
        <ul><li v-for="item in warnings" :key="item.code"><code>{{ item.code }}</code> {{ item.message }}</li></ul>
      </div>
    </section>
  </DataState>
</template>

<style scoped>
.evidence360 { margin: 16px 0; padding: 14px 16px; border: 1px solid #d7e4f5; border-radius: 8px; background: #f8fbff; }
.evidence360__head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; margin-bottom: 10px; }
.evidence360__head h4 { margin: 0 0 4px; font-size: 16px; }
.evidence360__sub { color: #8792a2; font-size: 12px; }
.evidence360__tags { display: flex; gap: 6px; flex-wrap: wrap; }
.evidence360__next { margin-top: 4px; }
.evidence360__feedback { margin-bottom: 12px; }
.evidence360__metrics { display: grid; grid-template-columns: repeat(6, minmax(0, 1fr)); gap: 8px; margin: 12px 0; }
.evidence360__metric { background: #fff; border: 1px solid #e5edf7; border-radius: 6px; padding: 8px 10px; display: flex; flex-direction: column; gap: 4px; }
.evidence360__metric span { font-size: 12px; color: #7a8798; }
.evidence360__metric strong { font-size: 18px; color: #1f2d3d; }
.evidence360__cols { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
.evidence360__list { margin-top: 12px; }
.evidence360__list h5 { margin: 0 0 6px; font-size: 13px; }
.evidence360__list ul { margin: 0; padding-left: 18px; }
.evidence360__list li { margin: 4px 0; font-size: 13px; }
.evidence360 time { color: #6b7a8e; }
</style>
