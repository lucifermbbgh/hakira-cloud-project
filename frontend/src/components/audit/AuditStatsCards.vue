<script setup lang="ts">
import { computed } from 'vue'

import type { AuditStats } from '@/types/audit'
import { formatDateTime } from '@/utils/formatDateTime'

const props = defineProps<{ stats: AuditStats }>()
const criticalCount = computed(() =>
  props.stats.openBySeverity
    .filter((item) => item.severity === 'CRITICAL')
    .reduce((total, item) => total + item.count, 0),
)
</script>

<template>
  <div class="metric-grid">
    <div class="metric-card">
      <div class="metric-card__label">累计命中</div>
      <div class="metric-card__value">{{ stats.totalFindings }}</div>
      <div class="metric-card__hint">全部状态的规则命中</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">待处置</div>
      <div class="metric-card__value audit-open-count">{{ stats.openFindings }}</div>
      <div class="metric-card__hint">OPEN 状态异常</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">严重待处置</div>
      <div class="metric-card__value">{{ criticalCount }}</div>
      <div class="metric-card__hint">CRITICAL 且 OPEN</div>
    </div>
    <div class="metric-card">
      <div class="metric-card__label">最近跑批命中</div>
      <div class="metric-card__value">{{ stats.lastRun?.hitCount ?? '--' }}</div>
      <div class="metric-card__hint">{{ stats.lastRun ? formatDateTime(stats.lastRun.startTime) : '暂无跑批' }}</div>
    </div>
  </div>
</template>
