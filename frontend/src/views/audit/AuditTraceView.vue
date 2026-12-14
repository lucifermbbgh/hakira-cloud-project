<script setup lang="ts">
import { ArrowLeft, Refresh } from '@element-plus/icons-vue'
import { computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getAuditTrace } from '@/api/audit'
import TraceTimeline from '@/components/audit/TraceTimeline.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'

const route = useRoute()
const router = useRouter()
const traceRequest = useRequest(getAuditTrace)
const trace = computed(() => traceRequest.data.value)
const entryId = computed(() => String(route.params.entryId || ''))

async function load(): Promise<void> {
  if (entryId.value) await traceRequest.execute(entryId.value)
}

watch(entryId, load, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="凭证全链路追溯" description="核对凭证、会计分录、辅助核算与关联库存流水">
      <template #extra>
        <el-button :icon="ArrowLeft" @click="router.push({ name: 'VoucherDetail', params: { entryId } })">返回凭证详情</el-button>
        <el-button :icon="Refresh" :loading="traceRequest.loading.value" @click="load">刷新</el-button>
      </template>
    </PageHeader>
    <DataState :loading="traceRequest.loading.value && !trace" :error="traceRequest.error.value" :empty="!trace && !traceRequest.loading.value && !traceRequest.error.value" empty-text="未找到追溯信息" @retry="load">
      <TraceTimeline v-if="trace" :trace="trace" />
    </DataState>
  </section>
</template>
