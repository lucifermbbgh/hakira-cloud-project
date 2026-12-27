<script setup lang="ts">
withDefaults(defineProps<{
  loading?: boolean
  error?: string
  empty?: boolean
  loadingText?: string
  emptyText?: string
  retryText?: string
}>(), {
  loading: false,
  error: '',
  empty: false,
  loadingText: '正在读取真实数据',
  emptyText: '当前没有记录',
  retryText: '重新读取',
})

defineEmits<{ retry: [] }>()
</script>

<template>
  <div v-if="loading" class="archive-data-state" role="status" aria-live="polite">
    <i class="archive-data-state__loader" aria-hidden="true" /><strong>{{ loadingText }}</strong>
  </div>
  <div v-else-if="error" class="archive-data-state archive-data-state--error" role="alert">
    <span class="archive-eyebrow">DATA REQUEST INTERRUPTED</span><strong>数据暂时无法读取</strong><p>{{ error }}</p>
    <button type="button" @click="$emit('retry')">{{ retryText }} <span>↻</span></button>
  </div>
  <div v-else-if="empty" class="archive-data-state" data-testid="archive-empty-state">
    <span class="archive-data-state__empty-mark" aria-hidden="true">∅</span><strong>{{ emptyText }}</strong>
  </div>
  <slot v-else />
</template>

<style scoped>
.archive-data-state { display: flex; align-items: center; justify-content: center; flex-direction: column; min-height: 150px; padding: 28px; color: var(--archive-muted); text-align: center; border: 1px dashed var(--archive-line); gap: 10px; }
.archive-data-state strong { color: var(--archive-ink); font-size: 12px; font-weight: 500; }
.archive-data-state p { max-width: 600px; margin: 0; font-size: 11px; line-height: 1.6; overflow-wrap: anywhere; }
.archive-data-state button { margin-top: 6px; padding: 9px 14px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-size: 10px; }
.archive-data-state button:hover { background: var(--archive-accent); }
.archive-data-state--error { color: #804b3f; background: rgba(165, 87, 61, .055); border-color: rgba(128, 75, 63, .28); }
.archive-data-state--error strong { color: #71392d; }
.archive-data-state__loader { width: 140px; height: 1px; overflow: hidden; background: var(--archive-line); }
.archive-data-state__loader::after { display: block; width: 40%; height: 100%; content: ""; background: var(--archive-accent); animation: archive-data-loading 1s ease-in-out infinite alternate; }
.archive-data-state__empty-mark { color: var(--archive-accent); font-family: var(--archive-mono); font-size: 24px; }
@keyframes archive-data-loading { from { transform: translateX(-100%); } to { transform: translateX(350%); } }
</style>
