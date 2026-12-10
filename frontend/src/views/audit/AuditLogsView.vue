<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getAuditLogs } from '@/api/audit'
import AuditLogTable from '@/components/audit/AuditLogTable.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import { useRequest } from '@/composables/useRequest'

const route = useRoute()
const router = useRouter()
const logsRequest = useRequest(getAuditLogs)
const logPage = computed(() => logsRequest.data.value)
const page = ref(1)
const size = ref(20)

async function load(): Promise<void> {
  await logsRequest.execute({ page: page.value, size: size.value })
}

function syncQuery(): void {
  void router.replace({ name: 'AuditLogs', query: { page: String(page.value), size: String(size.value) } })
}

watch(() => route.query, (query) => {
  const queryPage = Number(query.page)
  const querySize = Number(query.size)
  page.value = Number.isInteger(queryPage) && queryPage > 0 ? queryPage : 1
  size.value = [10, 20, 50, 100].includes(querySize) ? querySize : 20
  void load()
}, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="操作审计日志" description="按时间倒序查看凭证、交易及专项业务的操作留痕">
      <template #extra><el-button :icon="Refresh" :loading="logsRequest.loading.value" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="logsRequest.loading.value && !logPage" :error="logsRequest.error.value" :empty="!logPage?.items.length && !logsRequest.loading.value && !logsRequest.error.value" empty-text="暂无操作审计日志" @retry="load">
        <AuditLogTable :logs="logPage?.items ?? []" />
      </DataState>
      <ServerPagination
        v-if="logPage"
        v-model:page="page"
        v-model:size="size"
        :total="logPage.total"
        :loading="logsRequest.loading.value"
        @change="syncQuery"
      />
    </el-card>
  </section>
</template>
