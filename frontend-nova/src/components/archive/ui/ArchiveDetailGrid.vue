<script setup lang="ts">
import type { ArchiveDetailItem } from '@/archive/contracts'
import ArchiveTechnicalId from '@/components/archive/ui/ArchiveTechnicalId.vue'

withDefaults(defineProps<{ items: ArchiveDetailItem[]; columns?: 1 | 2 | 3 }>(), { columns: 2 })
</script>

<template>
  <dl class="archive-detail-grid" :class="`archive-detail-grid--${columns}`">
    <div v-for="item in items" :key="item.label">
      <dt>{{ item.label }}</dt>
      <dd :class="{ 'is-mono': item.mono }">
        <ArchiveTechnicalId v-if="item.copy" label="" :value="String(item.value ?? '')" />
        <template v-else>{{ item.value === null || item.value === undefined || item.value === '' ? '--' : item.value }}</template>
      </dd>
    </div>
  </dl>
</template>

<style scoped>
.archive-detail-grid { display: grid; margin: 0; border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.archive-detail-grid--1 { grid-template-columns: 1fr; }
.archive-detail-grid--2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.archive-detail-grid--3 { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.archive-detail-grid > div { min-width: 0; padding: 12px 14px; border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); }
.archive-detail-grid dt { color: var(--archive-muted); font-size: 9px; }
.archive-detail-grid dd { margin: 7px 0 0; color: var(--archive-ink); font-size: 11px; line-height: 1.6; overflow-wrap: anywhere; }
.archive-detail-grid dd.is-mono { font-family: var(--archive-mono); font-size: 10px; }
@media (max-width: 680px) { .archive-detail-grid--2, .archive-detail-grid--3 { grid-template-columns: 1fr; } }
</style>
