<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { getAuxDimensions, getSubjects } from '@/api/dictionary'
import { getTradeAccounts, getTradeInstruments } from '@/api/trade'
import DataState from '@/components/common/DataState.vue'
import MoneyText from '@/components/common/MoneyText.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import { useRequest } from '@/composables/useRequest'

const activeTab = ref('subjects')
const requestState = useRequest(async () => {
  const [subjects, dimensions, instruments, accounts] = await Promise.all([getSubjects(), getAuxDimensions(), getTradeInstruments(), getTradeAccounts()])
  return { subjects, dimensions, instruments, accounts }
})
const data = computed(() => requestState.data.value)
const empty = computed(() => !!data.value && !data.value.subjects.length && !data.value.dimensions.length && !data.value.instruments.length && !data.value.accounts.length)
onMounted(requestState.execute)
</script>

<template>
  <section>
    <PageHeader title="基础字典" description="只读查看科目、辅助核算、交易标的和模拟账户，字典内容来自真实接口" />
    <el-card class="panel-card" shadow="never">
      <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="empty" @retry="requestState.execute">
        <el-tabs v-if="data" v-model="activeTab">
          <el-tab-pane :label="`会计科目（${data.subjects.length}）`" name="subjects">
            <el-table :data="data.subjects" border stripe height="620" row-key="code">
              <el-table-column prop="code" label="科目编码" min-width="130" /><el-table-column prop="name" label="科目名称" min-width="220" /><el-table-column prop="category" label="类别" min-width="130" /><el-table-column prop="balanceDirection" label="余额方向" min-width="120" />
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`辅助核算（${data.dimensions.length}）`" name="dimensions">
            <el-table :data="data.dimensions" border stripe row-key="code">
              <el-table-column prop="code" label="维度编码" min-width="170" /><el-table-column prop="name" label="维度名称" min-width="180" />
              <el-table-column label="维度值" min-width="430"><template #default="{ row }"><div class="aux-tags"><el-tag v-for="value in row.values" :key="value.code" effect="plain">{{ value.code }} · {{ value.name }}</el-tag></div></template></el-table-column>
            </el-table>
          </el-tab-pane>
          <el-tab-pane :label="`交易标的（${data.instruments.length}）`" name="instruments">
            <el-table :data="data.instruments" border stripe row-key="code"><el-table-column prop="code" label="标的代码" min-width="180" /><el-table-column prop="name" label="标的名称" min-width="220" /></el-table>
          </el-tab-pane>
          <el-tab-pane :label="`模拟账户（${data.accounts.length}）`" name="accounts">
            <el-table :data="data.accounts" border stripe row-key="accountId">
              <el-table-column prop="accountId" label="账户 ID" min-width="160" /><el-table-column prop="name" label="账户名称" min-width="180" />
              <el-table-column label="现金" min-width="160" align="right"><template #default="{ row }"><MoneyText :value="row.cashTotal" /></template></el-table-column>
              <el-table-column label="可用现金" min-width="160" align="right"><template #default="{ row }"><MoneyText :value="row.cashAvailable" /></template></el-table-column>
            </el-table>
          </el-tab-pane>
        </el-tabs>
      </DataState>
    </el-card>
  </section>
</template>
