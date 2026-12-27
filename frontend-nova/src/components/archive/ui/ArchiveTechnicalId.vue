<script setup lang="ts">
import { onUnmounted, ref } from 'vue'

const props = withDefaults(defineProps<{ value: string; label?: string }>(), { label: '技术标识' })
const copyState = ref<'idle' | 'copied' | 'failed'>('idle')
let timer = 0

async function copy(): Promise<void> {
  if (!props.value || !navigator.clipboard) {
    copyState.value = 'failed'
    return
  }
  try {
    await navigator.clipboard.writeText(props.value)
    copyState.value = 'copied'
    window.clearTimeout(timer)
    timer = window.setTimeout(() => { copyState.value = 'idle' }, 1600)
  } catch {
    copyState.value = 'failed'
  }
}

onUnmounted(() => window.clearTimeout(timer))
</script>

<template>
  <span class="archive-technical-id">
    <small v-if="label">{{ label }}</small><code :title="value">{{ value || '--' }}</code>
    <button v-if="value" type="button" :aria-label="`复制${label}`" @click.stop="copy">{{ copyState === 'copied' ? '已复制' : copyState === 'failed' ? '复制失败' : '复制' }}</button>
  </span>
</template>

<style scoped>
.archive-technical-id { display: inline-flex; align-items: center; min-width: 0; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; gap: 7px; }
.archive-technical-id small { flex: 0 0 auto; font-size: 7px; }
.archive-technical-id code { max-width: 230px; overflow: hidden; color: inherit; font-family: inherit; text-overflow: ellipsis; white-space: nowrap; }
.archive-technical-id button { flex: 0 0 auto; padding: 2px 4px; color: var(--archive-muted); background: transparent; border: 1px solid var(--archive-line); cursor: pointer; font-family: inherit; font-size: 7px; }
.archive-technical-id button:hover { color: var(--archive-accent); border-color: var(--archive-accent); }
</style>
