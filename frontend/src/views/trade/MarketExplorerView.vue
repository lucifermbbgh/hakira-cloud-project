<script setup lang="ts">
import dayjs from 'dayjs'
import { computed, onMounted, ref } from 'vue'
import type { EChartsOption } from 'echarts'

import { getDailyBars, getMarketDatasets, getMarketInstruments, getMarketJobs, getMinuteBars } from '@/api/market'
import BaseChart from '@/components/common/BaseChart.vue'
import DataState from '@/components/common/DataState.vue'
import PageHeader from '@/components/common/PageHeader.vue'
import ServerPagination from '@/components/common/ServerPagination.vue'
import { useRequest } from '@/composables/useRequest'
import { formatDateTime } from '@/utils/formatDateTime'

const code = ref('510300')
const keyword = ref('510300')
const adjust = ref<'none' | 'qfq' | 'hfq'>('qfq')
const barType = ref<'daily' | 'minute'>('daily')
const page = ref(1)
const size = ref(10)
const jobPage = ref(1)
const jobSize = ref(20)
const requestState = useRequest(async () => {
  const [instruments, jobs, datasets] = await Promise.all([
    getMarketInstruments({ keyword: keyword.value || undefined, page: page.value, size: size.value }),
    getMarketJobs({ page: jobPage.value, size: jobSize.value }), getMarketDatasets(),
  ])
  return { instruments, jobs, datasets }
})
const barsState = useRequest(async () => {
  if (barType.value === 'minute') return getMinuteBars({ code: code.value, interval: 5 })
  return getDailyBars({ code: code.value, start: dayjs().subtract(180, 'day').format('YYYY-MM-DD'), end: dayjs().format('YYYY-MM-DD'), adjust: adjust.value })
})
const data = computed(() => requestState.data.value)
const bars = computed(() => barsState.data.value)
const chartOption = computed<EChartsOption>(() => ({
  color: ['#315efb'], tooltip: { trigger: 'axis' }, grid: { left: 62, right: 24, top: 28, bottom: 60 },
  xAxis: { type: 'category', data: bars.value?.items?.map((item) => 'barTime' in item ? String(item.barTime ?? '') : item.tradeDate) ?? [], axisLabel: { rotate: 25 } },
  yAxis: { type: 'value', scale: true },
  series: [{ name: '收盘价', type: 'line', showSymbol: false, data: bars.value?.items?.map((item) => item.close) ?? [] }],
}))
async function load(): Promise<void> { await requestState.execute() }
async function loadBars(): Promise<void> { await barsState.execute() }
function selectInstrument(row: { code?: string }): void { if (row.code) { code.value = row.code; void loadBars() } }
onMounted(() => { void load(); void loadBars() })
</script>

<template>
  <section>
    <PageHeader title="行情研究与数据批次" description="检索真实标的、复权日线/分钟线以及采集任务和数据集版本" />
    <el-row :gutter="18">
      <el-col :span="9">
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">标的检索</div></template>
          <el-form inline @submit.prevent="page = 1; load()"><el-form-item><el-input v-model="keyword" clearable placeholder="代码或名称" style="width: 190px" /></el-form-item><el-form-item><el-button type="primary" native-type="submit">检索</el-button></el-form-item></el-form>
          <DataState :loading="requestState.loading.value && !data" :error="requestState.error.value" :empty="!data?.instruments.items.length && !requestState.loading.value" @retry="load">
            <el-table :data="data?.instruments.items ?? []" border stripe height="430" @row-click="selectInstrument">
              <el-table-column prop="code" label="代码" width="90" /><el-table-column prop="name" label="名称" min-width="145" />
              <el-table-column prop="assetType" label="类型" width="75" /><el-table-column prop="tPlus" label="T+" width="60" align="center" />
            </el-table>
          </DataState>
          <ServerPagination v-if="data" v-model:page="page" v-model:size="size" :total="data.instruments.total" :loading="requestState.loading.value" @change="load" />
        </el-card>
      </el-col>
      <el-col :span="15">
        <el-card class="panel-card" shadow="never">
          <template #header><div class="panel-title">{{ bars?.name || code }} <small>{{ code }} · {{ bars?.items?.length || 0 }} 根</small></div></template>
          <el-form inline @submit.prevent="loadBars">
            <el-form-item label="代码"><el-input v-model="code" style="width: 130px" /></el-form-item>
            <el-form-item label="周期"><el-radio-group v-model="barType" @change="loadBars"><el-radio-button value="daily">日线</el-radio-button><el-radio-button value="minute">5 分钟</el-radio-button></el-radio-group></el-form-item>
            <el-form-item v-if="barType === 'daily'" label="复权"><el-select v-model="adjust" style="width: 115px"><el-option label="不复权" value="none" /><el-option label="前复权" value="qfq" /><el-option label="后复权" value="hfq" /></el-select></el-form-item>
            <el-form-item><el-button type="primary" native-type="submit" :loading="barsState.loading.value">查询行情</el-button></el-form-item>
          </el-form>
          <DataState :loading="barsState.loading.value && !bars" :error="barsState.error.value" :empty="!bars?.items?.length && !barsState.loading.value" empty-text="当前条件没有行情" @retry="loadBars">
            <BaseChart v-if="bars?.items?.length" :option="chartOption" />
          </DataState>
        </el-card>
      </el-col>
    </el-row>
    <el-card class="panel-card reconcile-panel" shadow="never">
      <template #header><div class="panel-title">采集任务与数据集 <small>{{ data?.datasets.length || 0 }} 个批次</small></div></template>
      <el-table :data="data?.jobs.items ?? []" border stripe>
        <el-table-column prop="jobType" label="任务" min-width="150" /><el-table-column prop="targetCode" label="标的" width="110" /><el-table-column prop="targetName" label="名称" min-width="150" />
        <el-table-column prop="status" label="状态" width="110" /><el-table-column prop="message" label="结果" min-width="230" show-overflow-tooltip />
        <el-table-column label="创建时间" min-width="175"><template #default="{ row }">{{ formatDateTime(row.createdAt) }}</template></el-table-column>
      </el-table>
      <ServerPagination v-if="data" v-model:page="jobPage" v-model:size="jobSize" :total="data.jobs.total" :loading="requestState.loading.value" @change="load" />
    </el-card>
  </section>
</template>
