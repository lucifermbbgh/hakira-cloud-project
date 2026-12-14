<script setup lang="ts">
import dayjs from 'dayjs'
import { Search } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import type { TabPaneName } from 'element-plus'

import { getDetailLedger, getGeneralLedger, getJournal } from '@/api/report'
import LedgerEntriesTable from '@/components/accounting/LedgerEntriesTable.vue'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'
import { useDictionaryStore } from '@/stores/dictionary'

type LedgerTab = 'general' | 'detail' | 'journal'

const dictionary = useDictionaryStore()
const activeTab = ref<LedgerTab>('general')
const period = ref(dayjs().format('YYYYMM'))
const subjectCode = ref('')
const generalRequest = useRequest(getGeneralLedger)
const detailRequest = useRequest(getDetailLedger)
const journalRequest = useRequest(getJournal)
const generalItems = computed(() => generalRequest.data.value ?? [])
const detailItems = computed(() => detailRequest.data.value ?? [])
const journalItems = computed(() => journalRequest.data.value ?? [])

async function loadActive(): Promise<void> {
  if (!period.value) {
    ElMessage.warning('请选择会计期间')
    return
  }
  if (activeTab.value === 'general') {
    await generalRequest.execute(period.value)
  } else if (activeTab.value === 'detail') {
    if (!subjectCode.value) {
      ElMessage.warning('明细账需要选择会计科目')
      return
    }
    await detailRequest.execute(subjectCode.value, period.value)
  } else {
    await journalRequest.execute(period.value)
  }
}

function changeTab(name: TabPaneName): void {
  activeTab.value = name as LedgerTab
  void loadActive()
}

onMounted(() => {
  void loadActive()
  dictionary.load().catch(() => undefined)
})
</script>

<template>
  <section>
    <PageHeader title="账簿中心" description="按会计期间查询总账、明细账和日记账" />
    <el-card class="panel-card filter-card" shadow="never">
      <div class="report-filter">
        <el-form inline @submit.prevent="loadActive">
          <el-form-item label="会计期间">
            <el-date-picker v-model="period" type="month" value-format="YYYYMM" placeholder="YYYYMM" :clearable="false" style="width: 160px" />
          </el-form-item>
          <el-form-item v-if="activeTab === 'detail'" label="会计科目" required>
            <el-select v-model="subjectCode" filterable placeholder="请选择科目" :loading="dictionary.loading" style="width: 240px">
              <el-option v-for="subject in dictionary.subjects" :key="subject.code" :label="subject.code + ' ' + subject.name" :value="subject.code" />
            </el-select>
          </el-form-item>
          <el-form-item><el-button type="primary" :icon="Search" native-type="submit">查询</el-button></el-form-item>
        </el-form>
        <span class="text-muted">期间格式：YYYYMM；账簿接口暂不支持服务端分页</span>
      </div>
      <el-alert v-if="dictionary.error && activeTab === 'detail'" :title="dictionary.error" type="error" :closable="false" show-icon />
    </el-card>
    <el-card class="panel-card" shadow="never">
      <el-tabs v-model="activeTab" @tab-change="changeTab">
        <el-tab-pane label="总账" name="general">
          <DataState :loading="generalRequest.loading.value && !generalRequest.data.value" :error="generalRequest.error.value" :empty="!generalRequest.loading.value && generalItems.length === 0" @retry="loadActive">
            <el-table :data="generalItems" row-key="subjectCode" stripe v-loading="generalRequest.loading.value">
              <el-table-column type="expand" width="42">
                <template #default="{ row }"><div class="ledger-expand"><LedgerEntriesTable :items="row.entries ?? []" /></div></template>
              </el-table-column>
              <el-table-column prop="subjectCode" label="科目代码" width="110" fixed="left" />
              <el-table-column prop="subjectName" label="科目名称" min-width="140" fixed="left" />
              <el-table-column label="期初借方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.openingDebit" /></template></el-table-column>
              <el-table-column label="期初贷方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.openingCredit" /></template></el-table-column>
              <el-table-column label="本期借方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.periodDebit" /></template></el-table-column>
              <el-table-column label="本期贷方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.periodCredit" /></template></el-table-column>
              <el-table-column label="期末借方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.closingDebit" /></template></el-table-column>
              <el-table-column label="期末贷方" min-width="130" align="right"><template #default="{ row }"><MoneyText :value="row.closingCredit" /></template></el-table-column>
            </el-table>
          </DataState>
        </el-tab-pane>
        <el-tab-pane label="明细账" name="detail">
          <DataState :loading="detailRequest.loading.value && !detailRequest.data.value" :error="detailRequest.error.value" :empty="!detailRequest.loading.value && detailItems.length === 0" empty-text="请选择科目和期间后查询" @retry="loadActive">
            <LedgerEntriesTable :items="detailItems" />
          </DataState>
        </el-tab-pane>
        <el-tab-pane label="日记账" name="journal">
          <DataState :loading="journalRequest.loading.value && !journalRequest.data.value" :error="journalRequest.error.value" :empty="!journalRequest.loading.value && journalItems.length === 0" @retry="loadActive">
            <LedgerEntriesTable :items="journalItems" />
          </DataState>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </section>
</template>
