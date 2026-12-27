<script setup lang="ts">
import { computed } from 'vue'

export interface TradeChartSeries {
  name: string
  values: (number | null)[]
  color?: string
}

const props = withDefaults(defineProps<{ labels: string[]; series: TradeChartSeries[]; ariaLabel?: string }>(), { ariaLabel: '真实数据趋势图' })
const width = 720
const height = 250
const left = 58
const right = 20
const top = 22
const bottom = 44

const extent = computed(() => {
  const values = props.series.flatMap((item) => item.values).filter((value): value is number => value !== null && Number.isFinite(value))
  if (!values.length) return { min: 0, max: 1 }
  const min = Math.min(...values)
  const max = Math.max(...values)
  const padding = Math.max((max - min) * .12, Math.abs(max || min) * .02, .0001)
  return { min: min - padding, max: max + padding }
})

function points(values: (number | null)[]): string {
  const range = extent.value.max - extent.value.min || 1
  const count = Math.max(props.labels.length - 1, 1)
  return values.map((value, index) => {
    if (value === null || !Number.isFinite(value)) return ''
    const x = left + (index / count) * (width - left - right)
    const y = top + ((extent.value.max - value) / range) * (height - top - bottom)
    return `${x.toFixed(2)},${y.toFixed(2)}`
  }).filter(Boolean).join(' ')
}

function axisLabel(index: number): string {
  return props.labels[index] ?? ''
}

const labelIndexes = computed(() => [...new Set([0, Math.floor((props.labels.length - 1) / 2), props.labels.length - 1])].filter((index) => index >= 0))
</script>

<template>
  <figure class="trade-chart">
    <div class="trade-chart__legend"><span v-for="item in series" :key="item.name"><i :style="{ background: item.color || 'var(--archive-accent)' }" />{{ item.name }}</span></div>
    <svg :viewBox="`0 0 ${width} ${height}`" role="img" :aria-label="ariaLabel" preserveAspectRatio="xMidYMid meet">
      <line :x1="left" :y1="top" :x2="left" :y2="height - bottom" class="trade-chart__axis" />
      <line :x1="left" :y1="height - bottom" :x2="width - right" :y2="height - bottom" class="trade-chart__axis" />
      <text :x="left - 9" :y="top + 4" text-anchor="end">{{ extent.max.toFixed(2) }}</text>
      <text :x="left - 9" :y="height - bottom" text-anchor="end">{{ extent.min.toFixed(2) }}</text>
      <polyline v-for="item in series" :key="item.name" :points="points(item.values)" fill="none" :stroke="item.color || 'var(--archive-accent)'" stroke-width="2.2" vector-effect="non-scaling-stroke" />
      <template v-for="index in labelIndexes" :key="index">
        <text :x="left + (index / Math.max(labels.length - 1, 1)) * (width - left - right)" :y="height - 17" :text-anchor="index === 0 ? 'start' : index === labels.length - 1 ? 'end' : 'middle'">{{ axisLabel(index) }}</text>
      </template>
    </svg>
  </figure>
</template>

<style scoped>
.trade-chart { min-width: 0; margin: 0; }
.trade-chart__legend { display: flex; justify-content: flex-end; flex-wrap: wrap; margin-bottom: 8px; color: var(--archive-muted); font-size: 9px; gap: 16px; }
.trade-chart__legend span { display: inline-flex; align-items: center; gap: 6px; }
.trade-chart__legend i { width: 14px; height: 2px; }
.trade-chart svg { display: block; width: 100%; height: auto; min-height: 210px; overflow: visible; }
.trade-chart text { fill: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.trade-chart__axis { stroke: var(--archive-line); stroke-width: 1; }
</style>
