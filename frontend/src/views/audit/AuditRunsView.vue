<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted, ref } from 'vue'

import { getAuditRuns } from '@/api/audit'
import AuditRunTable from '@/components/audit/AuditRunTable.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'

const runsRequest = useRequest(getAuditRuns)
const runs = computed(() => runsRequest.data.value ?? [])
const limit = ref(20)

async function load(): Promise<void> {
  await runsRequest.execute(limit.value)
}

onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="审计跑批历史" description="查看规则执行结果、命中数量与部分失败原因">
      <template #extra>
        <el-select v-model="limit" style="width: 145px" @change="load">
          <el-option :value="20" label="最近 20 次" />
          <el-option :value="50" label="最近 50 次" />
          <el-option :value="100" label="最近 100 次" />
          <el-option :value="200" label="最近 200 次" />
        </el-select>
        <el-button :icon="Refresh" :loading="runsRequest.loading.value" @click="load">刷新</el-button>
      </template>
    </PageHeader>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="runsRequest.loading.value && !runsRequest.data.value" :error="runsRequest.error.value" :empty="!runs.length && !runsRequest.loading.value && !runsRequest.error.value" empty-text="暂无审计跑批历史" @retry="load">
        <AuditRunTable :runs="runs" />
      </DataState>
    </el-card>
  </section>
</template>
