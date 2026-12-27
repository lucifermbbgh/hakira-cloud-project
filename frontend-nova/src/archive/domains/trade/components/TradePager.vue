<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ page: number; size: number; total: number; loading?: boolean }>()
const emit = defineEmits<{ change: [page: number] }>()
const pageCount = computed(() => Math.max(1, Math.ceil(props.total / Math.max(props.size, 1))))
</script>

<template>
  <nav class="trade-pager" aria-label="服务端分页">
    <span>第 {{ page }} / {{ pageCount }} 页 · 共 {{ total.toLocaleString('zh-CN') }} 条</span>
    <div>
      <button type="button" :disabled="loading || page <= 1" @click="emit('change', page - 1)">上一页</button>
      <button type="button" :disabled="loading || page >= pageCount" @click="emit('change', page + 1)">下一页</button>
    </div>
  </nav>
</template>

<style scoped>
.trade-pager { display: flex; align-items: center; justify-content: space-between; padding-top: 15px; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 9px; gap: 14px; }
.trade-pager > div { display: flex; gap: 7px; }
.trade-pager button { padding: 7px 12px; color: var(--archive-ink); background: transparent; border: 1px solid var(--archive-line); cursor: pointer; font-size: 9px; }
.trade-pager button:hover:not(:disabled) { color: var(--archive-accent); border-color: var(--archive-accent); }
.trade-pager button:disabled { cursor: default; opacity: .4; }
</style>
