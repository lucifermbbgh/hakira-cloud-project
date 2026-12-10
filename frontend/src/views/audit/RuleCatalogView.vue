<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { computed, onMounted } from 'vue'

import { getAuditRules } from '@/api/audit'
import RuleCatalog from '@/components/audit/RuleCatalog.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'

const rulesRequest = useRequest(getAuditRules)
const rules = computed(() => rulesRequest.data.value ?? [])

async function load(): Promise<void> {
  await rulesRequest.execute()
}

onMounted(load)
</script>

<template>
  <section>
    <PageHeader title="审计规则目录" description="查看当前规则、审计实体、严重度与启用状态">
      <template #extra><el-button :icon="Refresh" :loading="rulesRequest.loading.value" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="rulesRequest.loading.value && !rulesRequest.data.value" :error="rulesRequest.error.value" :empty="!rules.length && !rulesRequest.loading.value && !rulesRequest.error.value" empty-text="暂无审计规则" @retry="load">
        <RuleCatalog :rules="rules" />
      </DataState>
    </el-card>
  </section>
</template>
