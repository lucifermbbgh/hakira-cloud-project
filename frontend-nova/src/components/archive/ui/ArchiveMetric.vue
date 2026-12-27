<script setup lang="ts">
import type { ArchiveTone } from '@/archive/contracts'

withDefaults(defineProps<{
  label: string
  value?: string | number
  hint?: string
  code?: string
  tone?: ArchiveTone
}>(), {
  value: '--',
  hint: '',
  code: '',
  tone: 'neutral',
})
</script>

<template>
  <article class="archive-metric" :class="`archive-metric--${tone}`">
    <div class="archive-metric__label"><span>{{ label }}</span><small v-if="code">{{ code }}</small></div>
    <strong class="archive-metric__value"><slot>{{ value }}</slot></strong>
    <p v-if="hint">{{ hint }}</p>
  </article>
</template>

<style scoped>
.archive-metric { min-width: 0; min-height: 128px; padding: 18px 20px; background: rgba(255,255,255,.2); border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); }
.archive-metric__label { display: flex; align-items: center; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; letter-spacing: .07em; gap: 10px; }
.archive-metric__label small { color: var(--archive-accent); font-size: 7px; }
.archive-metric__value { display: block; margin-top: 18px; color: var(--archive-ink); font-family: var(--archive-mono); font-size: clamp(23px, 2.2vw, 32px); font-weight: 400; line-height: 1.15; overflow-wrap: anywhere; }
.archive-metric p { margin: 10px 0 0; color: var(--archive-muted); font-size: 9px; line-height: 1.5; }
.archive-metric--success .archive-metric__value { color: var(--archive-ready); }
.archive-metric--warning .archive-metric__value { color: var(--archive-accent); }
.archive-metric--danger .archive-metric__value { color: #8a4437; }
.archive-metric--info .archive-metric__value { color: #4e6872; }
</style>
