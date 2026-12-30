<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { getHumanInFlightDetail } from '@/api/human'
import DataState from '@/components/common/DataState.vue'
import { useRequest } from '@/composables/useRequest'

const props = defineProps<{ modelValue: boolean; parentDecisionId: string; accountId: string; asOfDate?: string }>()
const emit = defineEmits<{ 'update:modelValue': [boolean] }>()
const visible = computed({ get: () => props.modelValue, set: (value: boolean) => emit('update:modelValue', value) })
const keyword = ref('')
const state = useRequest(getHumanInFlightDetail)
const detail = computed(() => state.data.value)
const items = computed(() => {
  const search = keyword.value.trim().toLowerCase()
  if (!search) return detail.value?.items ?? []
  return (detail.value?.items ?? []).filter((item) => `${item.name}${item.actionText}${item.statusText}`.toLowerCase().includes(search))
})
watch(() => [props.modelValue, props.parentDecisionId, props.accountId, props.asOfDate] as const, ([isVisible, id, accountId, asOfDate]) => {
  if (!isVisible || !id || !accountId) return
  keyword.value = ''
  void state.execute(id, { accountId, asOfDate })
}, { immediate: true })
function retry(): void {
  if (props.parentDecisionId && props.accountId) void state.execute(props.parentDecisionId, { accountId: props.accountId, asOfDate: props.asOfDate })
}
</script>

<template>
  <el-drawer v-model="visible" size="88%" direction="rtl" destroy-on-close :title="detail?.title || '逐股持仓处置'" data-testid="inflight-detail-drawer">
    <DataState :loading="state.loading.value && !detail" :error="state.error.value" :empty="!detail && !state.loading.value" empty-text="没有找到该日的持仓处置详情" @retry="retry">
      <template v-if="detail">
        <div class="inflight-detail__heading">
          <el-tag :type="detail.summary.needActionCount > 0 ? 'warning' : 'success'">{{ detail.statusText }}</el-tag>
          <span>处置时点：{{ detail.exitDecisionDate || detail.asOfDate }} · 开盘持仓快照</span>
        </div>
        <p class="inflight-detail__conclusion">{{ detail.conclusionText }}</p>
        <div class="inflight-detail__metrics">
          <div><span>持仓股票</span><strong>{{ detail.summary.itemCount }} 只</strong></div>
          <div><span>需要处理</span><strong>{{ detail.summary.needActionCount }} 项</strong></div>
          <div><span>继续观察</span><strong>{{ detail.summary.watchCount }} 项</strong></div>
          <div><span>已有结果</span><strong>{{ detail.summary.doneCount }} 项</strong></div>
          <div><span>持有 / 可卖</span><strong>{{ detail.summary.heldQty }} / {{ detail.summary.availableQty }} 股</strong></div>
        </div>
        <el-alert title="开盘未触发不等于全天不卖出；盘中或收盘结果以每行的实际说明为准。历史回放成交不是新的正式前瞻订单。" type="info" :closable="false" class="page-notice" />
        <div class="inflight-detail__toolbar">
          <el-input v-model="keyword" clearable placeholder="在当前组内搜索股票名称或处置状态" style="width: 320px" />
          <span>当前组共 {{ detail.items.length }} 项，显示 {{ items.length }} 项</span>
        </div>
        <el-table :data="items" border stripe row-key="stockCode" max-height="620">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="inflight-evidence">
                <section><strong>为什么这样判断</strong><p>{{ row.reasonText || '未提供具体原因' }}</p></section>
                <section v-for="item in row.evidence" :key="item.id"><strong>{{ item.label }}</strong><p>{{ item.summary }}</p></section>
                <el-collapse><el-collapse-item title="技术详情（原始编号与字段）" name="technical"><pre class="json-panel">{{ JSON.stringify(row.technicalDetails, null, 2) }}</pre></el-collapse-item></el-collapse>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="name" label="股票名称" min-width="115" fixed="left" />
          <el-table-column prop="holdingText" label="持有与可卖" min-width="220" />
          <el-table-column prop="actionText" label="处置判断" min-width="180" />
          <el-table-column prop="reasonText" label="判断依据" min-width="300" show-overflow-tooltip />
          <el-table-column prop="resultText" label="成交或回放结果" min-width="230" show-overflow-tooltip />
          <el-table-column label="复盘" min-width="125"><template #default="{ row }"><el-tag :type="row.reviewed ? 'success' : 'info'" effect="plain">{{ row.reviewText || '尚未复盘' }}</el-tag></template></el-table-column>
        </el-table>
        <el-empty v-if="!items.length" description="当前组内没有匹配的处置记录" :image-size="72" />
        <el-collapse v-if="detail.warnings.length || detail.evidence.length" class="inflight-detail__notes">
          <el-collapse-item title="查看本组口径说明与证据" name="notes">
            <div class="inflight-note" v-for="warning in detail.warnings" :key="warning.text"><strong>{{ warning.text }}</strong><p>{{ warning.whatToDo }}</p></div>
            <div class="inflight-note" v-for="item in detail.evidence" :key="item.id"><strong>{{ item.label }}</strong><p>{{ item.summary }}</p></div>
            <el-collapse><el-collapse-item title="本组技术详情" name="groupTechnical"><pre class="json-panel">{{ JSON.stringify(detail.technicalDetails, null, 2) }}</pre></el-collapse-item></el-collapse>
          </el-collapse-item>
        </el-collapse>
      </template>
    </DataState>
  </el-drawer>
</template>

<style scoped>
.inflight-detail__heading { display: flex; align-items: center; gap: 12px; }
.inflight-detail__heading > span { color: var(--app-muted); font-size: 12px; }
.inflight-detail__conclusion { margin: 16px 0; color: #33445f; font-size: 15px; line-height: 1.85; }
.inflight-detail__metrics { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; margin-bottom: 16px; }
.inflight-detail__metrics > div { padding: 13px 15px; border: 1px solid var(--app-border); border-radius: 8px; background: #f8faff; }
.inflight-detail__metrics span { display: block; color: var(--app-muted); font-size: 11px; }
.inflight-detail__metrics strong { display: block; margin-top: 6px; font-size: 17px; }
.inflight-detail__toolbar { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin: 16px 0; }
.inflight-detail__toolbar > span { color: var(--app-muted); font-size: 12px; }
.inflight-evidence { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; padding: 16px 24px; background: #f8faff; }
.inflight-evidence section { padding: 14px; border-radius: 8px; background: #fff; }
.inflight-evidence p, .inflight-note p { margin: 6px 0 0; color: #5c6b81; line-height: 1.7; }
.inflight-evidence .el-collapse, .inflight-evidence pre { grid-column: 1 / -1; }
.inflight-detail__notes { margin-top: 18px; }
.inflight-note { margin-bottom: 12px; padding: 12px 14px; border-radius: 8px; background: #f7f9fc; }
@media (max-width: 1100px) { .inflight-detail__metrics { grid-template-columns: repeat(2, 1fr); } }
</style>
