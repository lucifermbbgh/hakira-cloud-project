<script setup lang="ts">
import { computed, ref, watch } from 'vue'

import { getHumanDecisionBrief } from '@/api/human'
import type { QuantDecisionItem } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import { useRequest } from '@/composables/useRequest'

const props = defineProps<{ decisionId: string; items: QuantDecisionItem[] }>()
const focusCode = ref('')
const state = useRequest(getHumanDecisionBrief)
const brief = computed(() => state.data.value)
const riskType = computed(() => brief.value?.risks.some((item) => item.level === 'high') ? 'warning' : 'info')

watch(() => props.decisionId, () => {
  focusCode.value = ''
  state.reset()
  if (props.decisionId) void state.execute(props.decisionId)
}, { immediate: true })

function changeFocus(): void {
  if (props.decisionId) void state.execute(props.decisionId, focusCode.value || undefined)
}
function retry(): void {
  if (props.decisionId) void state.execute(props.decisionId, focusCode.value || undefined)
}
</script>

<template>
  <section class="decision-brief" data-testid="decision-human-brief">
    <DataState :loading="state.loading.value && !brief" :error="state.error.value" :empty="!brief && !state.loading.value" empty-text="暂无事前决策简报" @retry="retry">
      <template v-if="brief">
        <div class="brief-heading">
          <div>
            <span class="brief-eyebrow">事前评价 · 数据截至 {{ brief.asOfDate }}</span>
            <h2>{{ brief.title }}</h2>
          </div>
          <div class="brief-focus">
            <el-tag type="info" effect="plain">{{ brief.statusText }}</el-tag>
            <el-select v-model="focusCode" filterable clearable placeholder="选择一只股票查看入选理由" style="width: 240px" @change="changeFocus">
              <el-option v-for="item in props.items" :key="item.code" :label="item.name" :value="item.code" />
            </el-select>
          </div>
        </div>

        <div class="brief-conclusion">
          <strong>这次决策怎么说</strong>
          <p>{{ brief.conclusionText }}</p>
          <div class="brief-action"><span>接下来</span>{{ brief.actionText }}</div>
        </div>

        <section class="brief-section">
          <div class="brief-section__title"><h3>为什么这样判断</h3><span v-if="brief.focusStockName">以 {{ brief.focusStockName }} 为例，最多列出三项真实依据</span></div>
          <div v-if="brief.reasons.length" class="brief-reasons">
            <article v-for="(reason, index) in brief.reasons" :key="`${reason.metricLabel}-${index}`">
              <span class="brief-reason__index">{{ index + 1 }}</span>
              <div><strong>{{ reason.metricLabel || '规则依据' }}</strong><p>{{ reason.text }}</p><small v-if="reason.description">{{ reason.description }}</small></div>
              <el-tag v-if="reason.contributionText" effect="plain" type="info">{{ reason.contributionText }}</el-tag>
            </article>
          </div>
          <el-empty v-else description="本次没有可解释的规则评分明细" :image-size="64" />
        </section>

        <div class="brief-two-columns">
          <section class="brief-section">
            <div class="brief-section__title"><h3>需要知道的风险</h3></div>
            <el-alert :type="riskType" :closable="false" show-icon>
              <ul class="brief-risk-list"><li v-for="risk in brief.risks" :key="risk.text"><el-tag v-if="risk.levelText" size="small" :type="risk.level === 'high' ? 'danger' : risk.level === 'medium' ? 'warning' : 'info'">{{ risk.levelText }}</el-tag>{{ risk.text }}</li></ul>
            </el-alert>
          </section>
          <section class="brief-section brief-confidence">
            <div class="brief-section__title"><h3>证据有多可靠</h3><el-tag type="warning">{{ brief.confidence.label }}</el-tag></div>
            <p>{{ brief.confidence.sampleText || '暂无可用的样本说明' }}</p>
            <p>{{ brief.confidence.explanation || '暂无补充解释' }}</p>
          </section>
        </div>

        <section v-if="brief.feedbackUse" class="brief-feedback" data-testid="decision-feedback-use">
          <div><span class="brief-feedback__label">过去交易经验有没有参与这次买入</span><h3>{{ brief.feedbackUse.stateText }}</h3><p>{{ brief.feedbackUse.reason }}</p></div>
          <el-tag type="warning" effect="light">未形成买入依据</el-tag>
        </section>
        <el-alert v-else title="后端未提供本次反馈经验的使用说明，不能推断它已参与买入。" type="info" :closable="false" />

        <section v-if="brief.reviewSummary" class="brief-review">
          <strong>{{ brief.reviewSummary.label || '决策后的回看' }}</strong>
          <span>这是决策之后的结果，不是当时的买入理由</span>
          <p>{{ brief.reviewSummary.text || '尚未形成复盘' }}</p>
        </section>

        <el-collapse class="brief-technical">
          <el-collapse-item title="查看解释来源与技术详情" name="evidence">
            <div class="brief-evidence-list">
              <article v-for="item in brief.evidence" :key="item.id"><strong>{{ item.label }}</strong><p>{{ item.summary }}</p></article>
            </div>
            <el-alert title="以下原始编号、字段和快照仅供审计与技术复核，不是交易员的默认阅读内容。" type="info" :closable="false" />
            <pre class="json-panel">{{ JSON.stringify(brief.technicalDetails, null, 2) }}</pre>
          </el-collapse-item>
        </el-collapse>
      </template>
    </DataState>
  </section>
</template>

<style scoped>
.decision-brief { color: #23324d; }
.brief-heading { display: flex; justify-content: space-between; align-items: flex-start; gap: 18px; margin-bottom: 18px; }
.brief-eyebrow { color: #7485a5; font-size: 12px; }
.brief-heading h2 { margin: 7px 0 0; color: #17233c; font-size: 22px; }
.brief-focus { display: flex; align-items: center; gap: 10px; }
.brief-conclusion { padding: 20px 22px; border: 1px solid #d9e4fb; border-radius: 12px; background: linear-gradient(135deg, #f3f7ff, #fbfdff); }
.brief-conclusion > strong { color: #315efb; font-size: 13px; }
.brief-conclusion > p { margin: 9px 0 14px; font-size: 16px; line-height: 1.85; }
.brief-action { padding-top: 12px; border-top: 1px solid #e0e9f9; color: #455673; font-size: 13px; line-height: 1.7; }
.brief-action > span { margin-right: 10px; color: #7586a6; }
.brief-section { margin-top: 22px; }
.brief-section__title { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 12px; }
.brief-section__title h3 { margin: 0; font-size: 16px; }
.brief-section__title > span { color: var(--app-muted); font-size: 12px; }
.brief-reasons { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.brief-reasons article { position: relative; display: flex; flex-direction: column; align-items: flex-start; gap: 10px; min-height: 174px; padding: 18px; border: 1px solid var(--app-border); border-radius: 10px; background: #fff; }
.brief-reason__index { position: absolute; top: 14px; right: 16px; color: #d4ddeb; font-size: 25px; font-weight: 700; }
.brief-reasons strong { color: #315efb; font-size: 13px; }
.brief-reasons p { margin: 8px 0; line-height: 1.75; }
.brief-reasons small { color: var(--app-muted); line-height: 1.5; }
.brief-two-columns { display: grid; grid-template-columns: 1.35fr 1fr; gap: 16px; }
.brief-two-columns .brief-section { padding: 18px; border: 1px solid var(--app-border); border-radius: 10px; }
.brief-two-columns .brief-section__title { margin-bottom: 12px; }
.brief-risk-list { display: flex; flex-direction: column; gap: 10px; margin: 0; padding-left: 18px; line-height: 1.65; }
.brief-risk-list .el-tag { margin-right: 8px; }
.brief-confidence p { color: #5a6a82; font-size: 13px; line-height: 1.75; }
.brief-feedback { display: flex; justify-content: space-between; align-items: flex-start; gap: 20px; margin-top: 18px; padding: 18px 20px; border: 1px solid #f0d8a6; border-radius: 10px; background: #fffaf0; }
.brief-feedback__label { color: #92703c; font-size: 12px; }
.brief-feedback h3 { margin: 7px 0; color: #78551e; font-size: 16px; }
.brief-feedback p { margin: 0; color: #786749; font-size: 13px; line-height: 1.75; }
.brief-review { margin-top: 14px; padding: 14px 18px; border-left: 3px solid #b7c4d9; background: #f7f9fc; }
.brief-review > span { margin-left: 12px; color: var(--app-muted); font-size: 12px; }
.brief-review p { margin: 7px 0 0; color: #53627a; line-height: 1.65; }
.brief-technical { margin-top: 20px; }
.brief-evidence-list { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; margin-bottom: 16px; }
.brief-evidence-list article { padding: 14px; border-radius: 8px; background: #f7f9fc; }
.brief-evidence-list p { margin: 7px 0 0; color: #5d6b81; font-size: 13px; line-height: 1.65; }
@media (max-width: 1100px) { .brief-heading, .brief-focus { flex-direction: column; } .brief-reasons, .brief-two-columns { grid-template-columns: 1fr; } }
</style>
