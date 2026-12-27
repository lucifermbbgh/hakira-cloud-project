<script setup lang="ts">
withDefaults(defineProps<{ title: string; eyebrow?: string; meta?: string }>(), { eyebrow: '', meta: '' })
</script>

<template>
  <section class="trade-section">
    <header class="trade-section__header">
      <div><span v-if="eyebrow" class="archive-eyebrow">{{ eyebrow }}</span><h2>{{ title }}</h2></div>
      <small v-if="meta">{{ meta }}</small>
    </header>
    <div class="trade-section__body"><slot /></div>
  </section>
</template>

<style scoped>
.trade-section { min-width: 0; background: rgba(255,255,255,.13); border: 1px solid var(--archive-line); }
.trade-section__header { display: flex; align-items: flex-end; justify-content: space-between; min-height: 70px; padding: 15px 18px; border-bottom: 1px solid var(--archive-line); gap: 16px; }
.trade-section__header h2 { margin: 6px 0 0; color: var(--archive-ink); font-size: 16px; font-weight: 500; letter-spacing: -.02em; }
.trade-section__header small { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; line-height: 1.6; text-align: right; }
.trade-section__body { min-width: 0; padding: 18px; }
@media (max-width: 720px) { .trade-section__header { align-items: flex-start; flex-direction: column; } .trade-section__header small { text-align: left; } .trade-section__body { padding: 13px; } }
</style>
