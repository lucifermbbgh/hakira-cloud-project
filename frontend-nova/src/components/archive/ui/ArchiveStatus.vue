<script setup lang="ts">
import { computed } from 'vue'

import type { ArchiveTone } from '@/archive/contracts'

const props = withDefaults(defineProps<{ status: string | null | undefined; label?: string }>(), { label: '' })

const labels: Record<string, string> = {
  ACTIVE: '生效中', BOOKED: '已入账', CANCELLED: '已取消', CLOSED: '已闭环', CONFIRMED: '待执行',
  DONE: '已完成', DRAFT: '待确认', EMPTY: '暂无数据', ERROR: '错误', EXPIRED: '已过期',
  FAIL: '未通过', FAILED: '失败', FILLED: '已成交', HIGH: '高风险', MEDIUM: '中风险',
  NEW: '新建', NORMAL: '正常', OK: '正常', OPEN: '待处理', PARTIALLY_FILLED: '部分成交',
  PASS: '通过', PENDING: '等待中', PUBLISHED: '已发布', REJECTED: '已拒绝', RUNNING: '运行中',
  STALE: '心跳过期', SUCCESS: '成功', TEST: '测试证据', UNKNOWN: '未知', WARN: '警告',
}

const rawStatus = computed(() => props.status || 'UNKNOWN')
const text = computed(() => props.label || labels[rawStatus.value.toUpperCase()] || rawStatus.value)
const tone = computed<ArchiveTone>(() => {
  const status = rawStatus.value.toUpperCase()
  if (['SUCCESS', 'CLOSED', 'FILLED', 'PUBLISHED', 'PASS', 'ACTIVE', 'RUNNING', 'OK', 'NORMAL', 'BOOKED', 'DONE'].includes(status)) return 'success'
  if (['HIGH', 'FAILED', 'FAIL', 'REJECTED', 'ERROR', 'OPEN', 'STALE'].includes(status)) return 'danger'
  if (['MEDIUM', 'DRAFT', 'CONFIRMED', 'NEW', 'PARTIALLY_FILLED', 'PENDING', 'EXPIRED', 'WARN'].includes(status)) return 'warning'
  if (status === 'UNKNOWN' || status === 'EMPTY' || status === 'CANCELLED') return 'neutral'
  return 'info'
})
</script>

<template>
  <span class="archive-status" :class="`archive-status--${tone}`" :title="rawStatus"><i aria-hidden="true" />{{ text }}</span>
</template>

<style scoped>
.archive-status { display: inline-flex; align-items: center; width: fit-content; padding: 4px 7px; color: var(--archive-muted); background: rgba(115,118,109,.07); border: 1px solid rgba(115,118,109,.22); font-size: 9px; line-height: 1.2; white-space: nowrap; gap: 6px; }
.archive-status i { width: 4px; height: 4px; flex: 0 0 auto; background: currentColor; border-radius: 50%; }
.archive-status--success { color: var(--archive-ready); background: rgba(70,106,85,.06); border-color: rgba(70,106,85,.24); }
.archive-status--warning { color: #8a5d2c; background: rgba(165,111,53,.07); border-color: rgba(165,111,53,.28); }
.archive-status--danger { color: #8a4437; background: rgba(138,68,55,.06); border-color: rgba(138,68,55,.25); }
.archive-status--info { color: #4e6872; background: rgba(78,104,114,.06); border-color: rgba(78,104,114,.23); }
</style>
