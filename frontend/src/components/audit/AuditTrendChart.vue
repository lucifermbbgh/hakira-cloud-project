<script setup lang="ts">
import type { EChartsOption } from 'echarts'
import { computed } from 'vue'

import BaseChart from '@/components/common/BaseChart.vue'
import type { AuditStats } from '@/types/audit'

const props = defineProps<{ stats: AuditStats; type: 'trend' | 'severity' | 'rule' }>()

const option = computed<EChartsOption>(() => {
  const labels = props.type === 'trend'
    ? props.stats.trend.map((item) => item.day)
    : props.type === 'severity'
      ? props.stats.openBySeverity.map((item) => item.severity)
      : props.stats.openByRule.map((item) => item.ruleCode)
  const values = props.type === 'trend'
    ? props.stats.trend.map((item) => item.count)
    : props.type === 'severity'
      ? props.stats.openBySeverity.map((item) => item.count)
      : props.stats.openByRule.map((item) => item.count)
  return {
    color: [props.type === 'severity' ? '#d74b54' : '#315efb'],
    tooltip: { trigger: 'axis' },
    grid: { left: 48, right: 20, top: 24, bottom: props.type === 'rule' ? 76 : 44 },
    xAxis: {
      type: 'category',
      data: labels,
      axisLabel: { rotate: props.type === 'rule' ? 28 : 0, interval: 0 },
    },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{
      name: props.type === 'trend' ? '新增命中' : '待处置',
      type: props.type === 'trend' ? 'line' : 'bar',
      data: values,
      smooth: true,
      barMaxWidth: 42,
      areaStyle: props.type === 'trend' ? { opacity: 0.1 } : undefined,
    }],
  }
})
</script>

<template>
  <BaseChart :option="option" />
</template>
