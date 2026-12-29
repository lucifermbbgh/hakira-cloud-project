<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'

import type { QuantMetric } from '@/api/quant'
import DataState from '@/components/common/DataState.vue'
import StatusTag from '@/components/common/StatusTag.vue'

const props = defineProps<{ metrics: QuantMetric[] }>()
const router = useRouter()
const keyword = ref('')
const categories = ref<string[]>([])
const directions = ref<string[]>([])
const statuses = ref<string[]>([])
const versions = ref<string[]>([])
const categoryOptions = computed(() => [...new Set(props.metrics.map((metric) => metric.category).filter(Boolean))])
const directionOptions = computed(() => [...new Set(props.metrics.map((metric) => metric.direction).filter(Boolean))])
const statusOptions = computed(() => [...new Set(props.metrics.map((metric) => metric.status).filter(Boolean))])
const versionOptions = computed(() => [...new Set(props.metrics.map((metric) => metric.version).filter(Boolean))])
const filteredMetrics = computed(() => props.metrics.filter((metric) => {
  if (categories.value.length && !categories.value.includes(metric.category)) return false
  if (directions.value.length && !directions.value.includes(metric.direction)) return false
  if (statuses.value.length && !statuses.value.includes(metric.status)) return false
  if (versions.value.length && !versions.value.includes(metric.version)) return false
  const query = keyword.value.trim().toLowerCase()
  return !query || [metric.metricCode, metric.metricName, metric.formula, metric.description].some((value) => value.toLowerCase().includes(query))
}))
function openMetric(metricCode: string): void {
  void router.push({ name: 'QuantMetricDetail', params: { metricCode } })
}
function reset(): void {
  keyword.value = ''
  categories.value = []
  directions.value = []
  statuses.value = []
  versions.value = []
}
</script>

<template>
  <section data-testid="quant-metric-catalog">
    <el-alert title="指标目录与指标详情已分离。这里用于搜索和选择指标；参数、公式、观测序列与计算质量在独立详情页展示。" type="info" :closable="false" class="page-notice" />
    <el-card class="panel-card filter-card" shadow="never">
      <el-form label-position="top" @submit.prevent>
        <div class="metric-catalog-filters">
          <el-form-item label="搜索指标"><el-input v-model="keyword" clearable placeholder="中文名称、代码、公式或说明" /></el-form-item>
          <el-form-item label="分类（多选）"><el-select v-model="categories" multiple collapse-tags clearable><el-option v-for="item in categoryOptions" :key="item" :label="item" :value="item" /></el-select></el-form-item>
          <el-form-item label="方向（多选）"><el-select v-model="directions" multiple collapse-tags clearable><el-option v-for="item in directionOptions" :key="item" :label="item" :value="item" /></el-select></el-form-item>
          <el-form-item label="状态（多选）"><el-select v-model="statuses" multiple collapse-tags clearable><el-option v-for="item in statusOptions" :key="item" :label="item" :value="item" /></el-select></el-form-item>
          <el-form-item label="版本（多选）"><el-select v-model="versions" multiple collapse-tags clearable><el-option v-for="item in versionOptions" :key="item" :label="item" :value="item" /></el-select></el-form-item>
          <el-form-item label=" "><el-button @click="reset">重置筛选</el-button></el-form-item>
        </div>
      </el-form>
    </el-card>
    <el-card class="panel-card" shadow="never">
      <template #header><div class="panel-title">指标目录 <small>{{ filteredMetrics.length }} / {{ props.metrics.length }} 个真实定义 · 点击进入独立详情</small></div></template>
      <DataState :empty="filteredMetrics.length === 0" empty-text="没有符合筛选条件的指标">
        <el-table :data="filteredMetrics" border stripe row-key="metricCode" @row-click="(row: QuantMetric) => openMetric(row.metricCode)">
          <el-table-column label="指标（中文名 / 代码）" min-width="230"><template #default="{ row }"><div class="subject-cell"><el-button link type="primary" class="catalog-link" @click.stop="openMetric(row.metricCode)">{{ row.metricName }}</el-button><span>{{ row.metricCode }}</span></div></template></el-table-column>
          <el-table-column prop="category" label="分类" min-width="110" />
          <el-table-column prop="direction" label="方向" width="110" />
          <el-table-column label="滚动窗口" width="120" align="right"><template #default="{ row }">{{ row.windowDays }} 个交易日</template></el-table-column>
          <el-table-column prop="unit" label="单位" width="90" />
          <el-table-column prop="version" label="版本" width="85" />
          <el-table-column label="状态" width="100"><template #default="{ row }"><StatusTag :status="row.status" /></template></el-table-column>
          <el-table-column label="操作" width="130"><template #default="{ row }"><el-button link type="primary" :data-testid="`metric-detail-${row.metricCode}`" @click.stop="openMetric(row.metricCode)">查看指标</el-button></template></el-table-column>
        </el-table>
      </DataState>
    </el-card>
  </section>
</template>

<style scoped>
.metric-catalog-filters { display: grid; grid-template-columns: minmax(230px, 1.3fr) repeat(4, minmax(140px, .75fr) ) auto; gap: 0 14px; align-items: end; }
.metric-catalog-filters .el-select { width: 100%; }
.catalog-link { height: auto; padding: 0; font-weight: 600; }
@media (max-width: 1200px) { .metric-catalog-filters { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 640px) { .metric-catalog-filters { grid-template-columns: 1fr; } }
</style>
