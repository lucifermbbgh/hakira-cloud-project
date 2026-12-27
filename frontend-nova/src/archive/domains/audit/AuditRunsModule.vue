<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import type { ArchiveDirectoryEntry } from '@/archive/directory'
import { ArchiveDataState, ArchiveMetric, ArchiveMetricGrid } from '@/components/archive/ui'
import { useRequest } from '@/composables/useRequest'
import { getAuditRuns } from './api'
import AuditPage from './AuditPage.vue'
import AuditRunTable from './AuditRunTable.vue'
import { statusLabel } from './format'

defineProps<{ entry: ArchiveDirectoryEntry }>()

const runsRequest = useRequest(getAuditRuns)
const runs = computed(() => runsRequest.data.value ?? [])
const limit = ref(20)
const latest = computed(() => runs.value[0])
const totalHits = computed(() => runs.value.reduce((total, run) => total + run.hitCount, 0))
const totalNew = computed(() => runs.value.reduce((total, run) => total + run.newCount, 0))

async function load(): Promise<void> {
  await runsRequest.execute(limit.value)
}

onMounted(load)
</script>

<template>
  <AuditPage :entry="entry" data-testid="archive-domain-module" data-module-id="audit-runs">
    <template #actions><button class="archive-button" type="button" :disabled="runsRequest.loading.value" @click="load">重新读取 <span>↻</span></button></template>
    <div class="audit-archive-toolbar">
      <label class="audit-archive-field">历史读取上限
        <select v-model.number="limit" aria-label="跑批历史读取上限" @change="load">
          <option :value="20">最近 20 次</option><option :value="50">最近 50 次</option><option :value="100">最近 100 次</option><option :value="200">最近 200 次</option>
        </select>
      </label>
      <p class="audit-archive-note">当前读取 {{ runs.length }} 次真实执行。跑批历史只支持限量查询，不提供服务端分页。</p>
    </div>
    <ArchiveDataState
      :loading="runsRequest.loading.value && !runsRequest.data.value"
      :error="runsRequest.error.value"
      :empty="!runs.length && !runsRequest.loading.value && !runsRequest.error.value"
      loading-text="正在读取审计执行历史"
      empty-text="尚无审计跑批历史"
      @retry="load"
    >
      <ArchiveMetricGrid :columns="3">
        <ArchiveMetric label="最近一次执行" :value="latest ? statusLabel(latest.status) : '尚无记录'" hint="按接口返回顺序取最近一次" code="LATEST" :tone="latest?.status === 'DONE' ? 'success' : 'info'" />
        <ArchiveMetric label="本批列表异常命中" :value="totalHits.toLocaleString('zh-CN')" :hint="`当前 ${runs.length} 次执行的命中合计`" code="HITS" />
        <ArchiveMetric label="本批列表新增异常" :value="totalNew.toLocaleString('zh-CN')" hint="当前限量范围内的新异常合计" code="NEW" :tone="totalNew ? 'warning' : 'neutral'" />
      </ArchiveMetricGrid>
      <section class="archive-panel">
        <header class="archive-panel__header"><div><span class="archive-eyebrow">EXECUTION HISTORY</span><h2>规则执行结果与异常说明</h2><p>展开每次执行可查看完整结果和跑批技术标识</p></div></header>
        <div class="archive-panel__body"><AuditRunTable :runs="runs" /></div>
      </section>
    </ArchiveDataState>
  </AuditPage>
</template>
