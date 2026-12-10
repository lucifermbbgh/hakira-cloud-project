<script setup lang="ts">
import { Refresh } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { ackFinding, getAuditFindings } from '@/api/audit'
import { getErrorMessage } from '@/api/result'
import AckDialog from '@/components/audit/AckDialog.vue'
import FindingTable from '@/components/audit/FindingTable.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'
import type { AuditAckStatus, AuditFinding } from '@/types/audit'

const route = useRoute()
const router = useRouter()
const findingsRequest = useRequest(getAuditFindings)
const findings = computed(() => findingsRequest.data.value ?? [])
const status = ref('')
const limit = ref(100)
const dialogVisible = ref(false)
const selectedFinding = ref<AuditFinding | null>(null)
const ackLoading = ref(false)

async function load(): Promise<void> {
  await findingsRequest.execute({ status: status.value || undefined, limit: limit.value })
}

function syncQuery(): void {
  void router.replace({
    name: 'AuditFindings',
    query: { status: status.value || undefined, limit: String(limit.value) },
  })
}

function openAck(finding: AuditFinding): void {
  selectedFinding.value = finding
  dialogVisible.value = true
}

async function handleAck(payload: { status: AuditAckStatus; note: string }): Promise<void> {
  if (!selectedFinding.value) return
  ackLoading.value = true
  try {
    const updated = await ackFinding(selectedFinding.value.findingId, payload.status, payload.note.trim())
    if (updated === 1) ElMessage.success('审计命中处置成功')
    else ElMessage.warning('该命中未更新，可能已被处置或不存在')
    dialogVisible.value = false
    selectedFinding.value = null
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    ackLoading.value = false
  }
}

watch(() => route.query, (query) => {
  status.value = typeof query.status === 'string' ? query.status : ''
  const queryLimit = Number(query.limit)
  limit.value = [50, 100, 200].includes(queryLimit) ? queryLimit : 100
  void load()
}, { immediate: true })
</script>

<template>
  <section>
    <PageHeader title="异常命中" description="筛选规则命中并记录确认、误报或解决结果">
      <template #extra><el-button :icon="Refresh" :loading="findingsRequest.loading.value" @click="load">刷新</el-button></template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never">
      <el-form class="filter-form" inline>
        <el-form-item label="状态">
          <el-select v-model="status" clearable placeholder="全部状态" style="width: 190px" @change="syncQuery">
            <el-option label="待处置" value="OPEN" />
            <el-option label="已确认" value="ACK" />
            <el-option label="误报" value="FALSE_POSITIVE" />
            <el-option label="已解决" value="RESOLVED" />
          </el-select>
        </el-form-item>
        <el-form-item label="查询数量">
          <el-select v-model="limit" style="width: 150px" @change="syncQuery">
            <el-option :value="50" label="最近 50 条" />
            <el-option :value="100" label="最近 100 条" />
            <el-option :value="200" label="最近 200 条" />
          </el-select>
        </el-form-item>
        <span class="text-muted audit-limit-note">接口当前支持限量查询，不提供服务端分页</span>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never" v-loading="findingsRequest.loading.value && !!findingsRequest.data.value">
      <DataState :loading="findingsRequest.loading.value && !findingsRequest.data.value" :error="findingsRequest.error.value" :empty="!findings.length && !findingsRequest.loading.value && !findingsRequest.error.value" empty-text="当前筛选条件下没有审计命中" @retry="load">
        <FindingTable :findings="findings" :ack-loading="ackLoading" @ack="openAck" />
      </DataState>
    </el-card>
    <AckDialog v-model="dialogVisible" :finding="selectedFinding" :loading="ackLoading" @submit="handleAck" />
  </section>
</template>
