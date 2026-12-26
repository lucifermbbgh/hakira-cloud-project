<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ status: string | null | undefined }>()
const label = computed(() => props.status || 'UNKNOWN')
const tone = computed(() => {
  const status = label.value.toUpperCase()
  if (['SUCCESS', 'CLOSED', 'FILLED', 'PUBLISHED', 'PASS', 'ACTIVE', 'RUNNING', 'OK', 'NORMAL'].includes(status)) return 'success'
  if (['HIGH', 'FAILED', 'FAIL', 'REJECTED', 'ERROR', 'OPEN', 'STALE'].includes(status)) return 'danger'
  if (['MEDIUM', 'DRAFT', 'CONFIRMED', 'NEW', 'PARTIALLY_FILLED', 'PENDING', 'EXPIRED', 'ACKED', 'WARN'].includes(status)) return 'warning'
  return 'info'
})
</script>

<template>
  <span class="status-tag" :class="`status-tag--${tone}`">{{ label }}</span>
</template>
