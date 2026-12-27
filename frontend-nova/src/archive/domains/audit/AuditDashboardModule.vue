<script setup lang="ts">
import { computed, onMounted } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import { ArchiveDataState, ArchiveDetailGrid, ArchiveMetric, ArchiveMetricGrid, ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditStats } from './api'
import AuditPage from './AuditPage.vue'
import AuditRunTable from './AuditRunTable.vue'
import { formatDate, formatDateTime, severityLabel, statusLabel } from './format'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const statsRequest = useRequest(getAuditStats)
const stats = computed(() => statsRequest.data.value)
const statusEntries = computed(() => Object.entries(stats.value?.statusCounts ?? {}))
const highestOpenSeverity = computed(() => {
  const rows = stats.value?.openBySeverity ?? []
  return ['HIGH', 'MEDIUM', 'LOW', 'INFO'].map((severity) => rows.find((item) => item.severity.toUpperCase() === severity)).find(Boolean)
    ?? rows.slice().sort((a, b) => b.count - a.count)[0]
})
const trendMax = computed(() => Math.max(1, ...(stats.value?.trend.map((item) => item.count) ?? [0])))

async function load(): Promise<void> {
  await statsRequest.execute()
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-dashboard">
    <template #actions>
      <span v-if="statsRequest.loading.value && stats" class="audit-archive-refreshing" role="status">正在更新审计概况</span>
      <button class="archive-button" type="button" :disabled="statsRequest.loading.value" @click="load">重新读取 <span>↻</span></button>
    </template>
    <ArchiveDataState
      :loading="statsRequest.loading.value && !stats"
      :error="statsRequest.error.value"
      :empty="!stats && !statsRequest.loading.value && !statsRequest.error.value"
      loading-text="正在汇总规则命中与跑批结果"
      empty-text="当前没有可用的审计统计数据"
      @retry="load"
    >
      <template v-if="stats">
        <ArchiveMetricGrid :columns="4">
          <ArchiveMetric label="累计异常命中" :value="stats.totalFindings.toLocaleString('zh-CN')" hint="全部复核状态的规则命中" code="FINDINGS" />
          <ArchiveMetric label="待处理异常" :value="stats.openFindings.toLocaleString('zh-CN')" hint="仍需复核与闭环的异常" code="OPEN" :tone="stats.openFindings ? 'danger' : 'success'" />
          <ArchiveMetric
            :label="highestOpenSeverity ? `${severityLabel(highestOpenSeverity.severity)}待处理` : '严重度分布'"
            :value="highestOpenSeverity ? highestOpenSeverity.count.toLocaleString('zh-CN') : '0'"
            :hint="highestOpenSeverity ? '当前待处理异常的主要严重度' : '当前没有待处理异常'"
            code="SEVERITY"
            :tone="highestOpenSeverity?.severity === 'HIGH' ? 'danger' : 'warning'"
          />
          <ArchiveMetric
            label="最近一次审计执行"
            :value="stats.lastRun ? statusLabel(stats.lastRun.status) : '尚无记录'"
            :hint="stats.lastRun ? formatDateTime(stats.lastRun.startTime) : '等待首次规则执行'"
            code="LAST RUN"
            :tone="stats.lastRun?.status === 'DONE' ? 'success' : 'info'"
          />
        </ArchiveMetricGrid>

        <div class="audit-archive-section-grid">
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">SEVERITY / OPEN</span><h2>待处理异常严重度</h2></div><ArchiveStatus status="OPEN" label="待处理" /></header>
            <div class="archive-panel__body">
              <ul v-if="stats.openBySeverity.length" class="audit-archive-list">
                <li v-for="item in stats.openBySeverity" :key="item.severity">
                  <div><strong>{{ severityLabel(item.severity) }}</strong><small>需要按此严重度安排复核</small></div>
                  <b>{{ item.count.toLocaleString('zh-CN') }} 条</b>
                </li>
              </ul>
              <p v-else class="audit-archive-empty">当前没有待处理异常，严重度分布为空</p>
            </div>
          </section>
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">RULES / OPEN</span><h2>待处理异常规则</h2></div><span class="archive-eyebrow">{{ stats.openByRule.length }} 条规则</span></header>
            <div class="archive-panel__body">
              <ul v-if="stats.openByRule.length" class="audit-archive-list">
                <li v-for="item in stats.openByRule" :key="item.ruleCode">
                  <div><strong>{{ item.ruleName || '未命名审计规则' }}</strong><small>{{ item.ruleCode || '未提供规则编码' }}</small></div>
                  <b>{{ item.count.toLocaleString('zh-CN') }} 条</b>
                </li>
              </ul>
              <p v-else class="audit-archive-empty">当前没有按规则归集的待处理异常</p>
            </div>
          </section>
        </div>

        <div class="audit-archive-section-grid">
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">REVIEW / STATUS</span><h2>异常复核状态</h2></div></header>
            <div class="archive-panel__body">
              <ul v-if="statusEntries.length" class="audit-archive-list">
                <li v-for="[status, count] in statusEntries" :key="status">
                  <div><ArchiveStatus :status="status" :label="statusLabel(status)" /></div><b>{{ count.toLocaleString('zh-CN') }} 条</b>
                </li>
              </ul>
              <p v-else class="audit-archive-empty">尚无异常复核状态记录</p>
            </div>
          </section>
          <section class="archive-panel">
            <header class="archive-panel__header"><div><span class="archive-eyebrow">LAST 7 DAYS</span><h2>异常命中趋势</h2></div><span class="archive-eyebrow">按自然日</span></header>
            <div class="archive-panel__body">
              <ol v-if="stats.trend.length" class="audit-trend">
                <li v-for="item in stats.trend" :key="item.day">
                  <span>{{ formatDate(item.day) }}</span>
                  <div aria-hidden="true"><i :style="{ width: `${Math.max(item.count ? 4 : 0, item.count / trendMax * 100)}%` }" /></div>
                  <strong>{{ item.count.toLocaleString('zh-CN') }} 条</strong>
                </li>
              </ol>
              <p v-else class="audit-archive-empty">近 7 天没有可展示的异常命中趋势</p>
            </div>
          </section>
        </div>

        <section v-if="stats.lastRun" class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">LATEST EXECUTION</span><h2>{{ formatDateTime(stats.lastRun.startTime) }} 审计执行</h2><p>{{ stats.lastRun.errorMsg || '本次执行的业务结果与技术标识如下' }}</p></div><ArchiveStatus :status="stats.lastRun.status" :label="statusLabel(stats.lastRun.status)" /></header>
          <div class="archive-panel__body">
            <ArchiveDetailGrid :columns="3" :items="[
              { label: '检查规则', value: `${stats.lastRun.ruleCount} 条` },
              { label: '异常命中', value: `${stats.lastRun.hitCount} 条` },
              { label: '本次新增', value: `${stats.lastRun.newCount} 条` },
              { label: '开始时间', value: formatDateTime(stats.lastRun.startTime) },
              { label: '结束时间', value: formatDateTime(stats.lastRun.endTime) },
              { label: '异常说明', value: stats.lastRun.errorMsg || '无' },
            ]" />
            <ArchiveTechnicalId class="audit-archive-technical" label="跑批标识" :value="stats.lastRun.runId" />
          </div>
        </section>

        <section class="archive-panel">
          <header class="archive-panel__header"><div><span class="archive-eyebrow">RECENT RUNS</span><h2>最近审计执行</h2><p>统计接口返回的最近 {{ stats.recentRuns.length }} 次真实执行记录</p></div></header>
          <div class="archive-panel__body"><AuditRunTable :runs="stats.recentRuns" empty-text="暂无最近审计执行记录" /></div>
        </section>
      </template>
    </ArchiveDataState>
  </AuditPage>
</template>

<style scoped>
.audit-trend { display: flex; flex-direction: column; margin: 0; padding: 0; list-style: none; gap: 13px; }
.audit-trend li { display: grid; grid-template-columns: 84px minmax(80px, 1fr) 58px; align-items: center; color: var(--archive-muted); font-size: 9px; gap: 12px; }
.audit-trend li > div { height: 5px; background: var(--archive-paper-deep); }
.audit-trend i { display: block; height: 100%; background: var(--archive-accent); }
.audit-trend strong { color: var(--archive-ink); font-family: var(--archive-mono); font-size: 10px; font-weight: 400; text-align: right; }
</style>
