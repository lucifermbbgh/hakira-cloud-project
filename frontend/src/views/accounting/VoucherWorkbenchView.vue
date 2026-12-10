<script setup lang="ts">
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { executeEntryAction, searchEntries } from '@/api/entry'
import type { EntryAction, EntrySearchRequest, JournalEntry } from '@/api/entry'
import { getErrorMessage } from '@/api/result'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import VoucherForm from '@/components/accounting/VoucherForm.vue'
import VoucherTable from '@/components/accounting/VoucherTable.vue'
import { useRequest } from '@/composables/useRequest'
import { useDictionaryStore } from '@/stores/dictionary'
import { entryActionMeta } from '@/utils/entryActions'

const route = useRoute()
const router = useRouter()
const dictionary = useDictionaryStore()
const createVisible = ref(false)
const actingId = ref('')
const dateRange = ref<string[]>([])

function queryString(key: string): string {
  const value = route.query[key]
  return typeof value === 'string' ? value : ''
}

function queryNumber(key: string, fallback: number, maximum: number): number {
  const parsed = Number(queryString(key))
  return Number.isInteger(parsed) && parsed > 0 ? Math.min(parsed, maximum) : fallback
}

const filters = reactive({
  status: queryString('status'),
  accountCode: queryString('accountCode'),
  page: queryNumber('page', 1, Number.MAX_SAFE_INTEGER),
  size: queryNumber('size', 20, 200),
})
if (queryString('fromDate') && queryString('toDate')) {
  dateRange.value = [queryString('fromDate'), queryString('toDate')]
}

const listRequest = useRequest((payload: EntrySearchRequest) => searchEntries(payload))
const items = computed(() => listRequest.data.value?.items ?? [])
const total = computed(() => listRequest.data.value?.total ?? 0)

function syncUrl(): void {
  const query: Record<string, string> = {
    page: String(filters.page),
    size: String(filters.size),
  }
  if (filters.status) query.status = filters.status
  if (filters.accountCode) query.accountCode = filters.accountCode
  if (dateRange.value[0]) query.fromDate = dateRange.value[0]
  if (dateRange.value[1]) query.toDate = dateRange.value[1]
  void router.replace({ query })
}

async function load(): Promise<void> {
  syncUrl()
  await listRequest.execute({
    fromDate: dateRange.value[0] || undefined,
    toDate: dateRange.value[1] || undefined,
    accountCode: filters.accountCode || undefined,
    status: filters.status || undefined,
    page: filters.page,
    size: filters.size,
  })
}

function search(): void {
  filters.page = 1
  void load()
}

function reset(): void {
  filters.status = ''
  filters.accountCode = ''
  filters.page = 1
  filters.size = 20
  dateRange.value = []
  void load()
}

function openDetail(entry: JournalEntry): void {
  if (!entry.entryId) return
  void router.push({ name: 'VoucherDetail', params: { entryId: entry.entryId } })
}

async function handleAction(entry: JournalEntry, action: EntryAction): Promise<void> {
  if (!entry.entryId) return
  const meta = entryActionMeta[action]
  try {
    await ElMessageBox.confirm(meta.confirm, meta.label, { type: action === 'approve' || action === 'submit' ? 'info' : 'warning' })
  } catch {
    return
  }
  actingId.value = entry.entryId
  try {
    await executeEntryAction(action, entry.entryId)
    ElMessage.success(meta.label + '成功')
    await load()
  } catch (reason) {
    ElMessage.error(getErrorMessage(reason))
  } finally {
    actingId.value = ''
  }
}

async function onSaved(): Promise<void> {
  createVisible.value = false
  ElMessage.success('凭证保存成功')
  await load()
}

onMounted(() => {
  void load()
  dictionary.load().catch(() => undefined)
})
</script>

<template>
  <section>
    <PageHeader title="凭证工作台" description="凭证查询、录入、审核、冲销及作废；筛选条件同步到地址栏">
      <template #extra>
        <el-button :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="createVisible = true">录入凭证</el-button>
      </template>
    </PageHeader>
    <el-card class="panel-card filter-card" shadow="never">
      <el-form class="filter-form" inline @submit.prevent="search">
        <el-form-item label="凭证日期">
          <el-date-picker v-model="dateRange" type="daterange" value-format="YYYY-MM-DD" start-placeholder="开始日期" end-placeholder="结束日期" range-separator="至" style="width: 280px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filters.status" clearable placeholder="全部状态" style="width: 140px">
            <el-option label="草稿" value="DRAFT" />
            <el-option label="待审核" value="PENDING" />
            <el-option label="已入账" value="POSTED" />
            <el-option label="已冲销" value="REVERSED" />
            <el-option label="已作废" value="VOID" />
          </el-select>
        </el-form-item>
        <el-form-item label="会计科目">
          <el-select v-model="filters.accountCode" clearable filterable placeholder="全部科目" style="width: 210px" :loading="dictionary.loading">
            <el-option v-for="subject in dictionary.subjects" :key="subject.code" :label="subject.code + ' ' + subject.name" :value="subject.code" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" native-type="submit">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <DataState :loading="listRequest.loading.value && !listRequest.data.value" :error="listRequest.error.value" :empty="!listRequest.loading.value && items.length === 0" @retry="load">
        <VoucherTable :items="items" :loading="listRequest.loading.value" :acting-id="actingId" @detail="openDetail" @action="handleAction" />
        <ServerPagination v-model:page="filters.page" v-model:size="filters.size" :total="total" :loading="listRequest.loading.value" @change="load" />
      </DataState>
    </el-card>
    <el-dialog v-model="createVisible" title="录入凭证" width="min(1120px, 94vw)" top="4vh" destroy-on-close :close-on-click-modal="false">
      <VoucherForm @saved="onSaved" @cancel="createVisible = false" />
    </el-dialog>
  </section>
</template>
