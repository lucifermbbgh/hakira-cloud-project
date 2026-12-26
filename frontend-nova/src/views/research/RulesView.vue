<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getQuantRules } from '@/api/quant'
import type { QuantRule } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import NovaPanel from '@/components/common/NovaPanel.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import StatusTag from '@/components/common/StatusTag.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime, formatNumber } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const selectedRuleId = ref('')
const state = useRequest(getQuantRules)
const selected = computed(() => state.data.value?.find((item) => item.ruleId === selectedRuleId.value))
function selectRule(rule: QuantRule): void {
  selectedRuleId.value = rule.ruleId
  void router.replace({ query: { ruleId: rule.ruleId } })
}
async function load(): Promise<void> {
  const rules = await state.execute()
  if (!rules) return
  const queryId = typeof route.query.ruleId === 'string' ? route.query.ruleId : ''
  selectedRuleId.value = rules.find((item) => item.ruleId === queryId)?.ruleId ?? rules.find((item) => item.ruleId === 'QR-MED-SCORE-V1')?.ruleId ?? rules[0]?.ruleId ?? ''
}
onMounted(load)
</script>

<template>
  <div class="page-stack">
    <PageHeader kicker="RESEARCH / RULE BLUEPRINT" title="规则与参数" description="以蓝图方式审阅真实 TRIGGER 与 SCORE 规则。保留每一项条件、权重、版本和时间戳，本工作区为只读视图。">
      <span class="status-tag">READ ONLY</span>
    </PageHeader>
    <DataState :loading="state.loading.value && !state.data.value" :error="state.error.value" :empty="!state.loading.value && !state.error.value && !state.data.value?.length" empty-text="暂无规则" @retry="load">
      <div class="split-layout rules-layout">
        <NovaPanel index="01" title="规则目录" :subtitle="`${state.data.value?.length ?? 0} RULES`" flush>
          <div class="data-list" data-testid="rule-list">
            <button v-for="rule in state.data.value ?? []" :key="rule.ruleId" class="data-list__item" :class="{ 'is-active': selectedRuleId === rule.ruleId }" @click="selectRule(rule)">
              <div><div class="data-list__primary">{{ rule.ruleName }}</div><div class="data-list__secondary">{{ rule.ruleId }}</div></div>
              <StatusTag :status="rule.ruleType" />
            </button>
          </div>
        </NovaPanel>
        <NovaPanel v-if="selected" index="02" title="规则蓝图" :subtitle="`VERSION ${selected.version}`" data-testid="rule-detail">
          <template #extra><StatusTag :status="selected.status" /></template>
          <div class="rule-hero">
            <div><span class="kicker">{{ selected.ruleType }} / {{ selected.logicOp }}</span><h2>{{ selected.ruleName }}</h2><p>{{ selected.description || '未提供规则说明' }}</p></div>
            <div class="rule-version"><span>RULE VERSION</span><strong>{{ selected.version.toString().padStart(2, '0') }}</strong><small>{{ selected.topN ? `TOP ${selected.topN}` : 'TRIGGER MODE' }}</small></div>
          </div>
          <el-descriptions :column="3" border class="rule-descriptions">
            <el-descriptions-item label="规则 ID"><span class="entry-id">{{ selected.ruleId }}</span></el-descriptions-item>
            <el-descriptions-item label="行业范围">{{ selected.industryCode }}</el-descriptions-item>
            <el-descriptions-item label="组合逻辑">{{ selected.logicOp }}</el-descriptions-item>
            <el-descriptions-item label="创建人">{{ selected.createdBy || '--' }}</el-descriptions-item>
            <el-descriptions-item label="创建时间">{{ formatDateTime(selected.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="更新时间">{{ formatDateTime(selected.updatedAt) }}</el-descriptions-item>
          </el-descriptions>
          <div class="rule-flow"><span>INDUSTRY UNIVERSE</span><i>→</i><span>{{ selected.logicOp }} CONDITIONS</span><i>→</i><span>{{ selected.ruleType === 'SCORE' ? `WEIGHTED SCORE / TOP ${selected.topN ?? '--'}` : 'TRIGGERED SET' }}</span></div>
          <el-table :data="selected.items" class="rule-items">
            <el-table-column prop="seq" label="SEQ" width="65" align="center"><template #default="{ row, $index }">{{ row.seq ?? $index + 1 }}</template></el-table-column>
            <el-table-column label="指标代码" min-width="190"><template #default="{ row }"><span class="entry-id">{{ row.metricCode }}</span></template></el-table-column>
            <el-table-column v-if="selected.ruleType === 'TRIGGER'" label="操作符" width="100"><template #default="{ row }"><span class="operator">{{ row.operator || '--' }}</span></template></el-table-column>
            <el-table-column v-if="selected.ruleType === 'TRIGGER'" label="阈值 1 / 阈值 2" min-width="170" align="right"><template #default="{ row }">{{ formatNumber(row.threshold1, 6) }} / {{ formatNumber(row.threshold2, 6) }}</template></el-table-column>
            <el-table-column v-else label="权重" min-width="170" align="right"><template #default="{ row }"><div class="weight-cell"><span>{{ row.weight ?? '--' }}</span><div class="score-track"><span :style="{ width: `${Math.min(100, (row.weight ?? 0) * 100)}%` }" /></div></div></template></el-table-column>
            <el-table-column label="作用" min-width="150"><template #default>{{ selected.ruleType === 'SCORE' ? '参与加权评分' : '必须通过的条件' }}</template></el-table-column>
          </el-table>
        </NovaPanel>
      </div>
    </DataState>
  </div>
</template>

<style scoped>
.rules-layout { grid-template-columns: minmax(300px, .65fr) minmax(0, 1.6fr); align-items: start; }
.rule-hero { display: flex; justify-content: space-between; padding: 8px 0 24px; gap: 24px; }
.rule-hero h2 { margin: 10px 0; font-size: 25px; font-weight: 400; letter-spacing: -.03em; }
.rule-hero p { max-width: 600px; margin: 0; color: var(--text-secondary); font-size: 12px; line-height: 1.75; }
.rule-version { display: flex; align-items: flex-end; flex-direction: column; flex-shrink: 0; }
.rule-version > span { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
.rule-version strong { color: var(--accent-primary); font-family: var(--font-mono); font-size: 48px; font-weight: 300; line-height: 1.2; }
.rule-version small { color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; }
.rule-descriptions { margin-bottom: 20px; }
.rule-flow { display: flex; align-items: center; justify-content: center; margin-bottom: 20px; padding: 14px; color: var(--accent-primary); background: rgba(var(--accent-primary-rgb), .04); border: 1px solid var(--border-subtle); border-radius: 6px; font-family: var(--font-mono); font-size: 9px; gap: 16px; }
.rule-flow i { color: var(--text-muted); font-style: normal; }
.operator { color: var(--warning); font-family: var(--font-mono); }
.weight-cell { display: flex; align-items: center; justify-content: flex-end; gap: 12px; }
.weight-cell .score-track { max-width: 100px; }
</style>
