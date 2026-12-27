<script setup lang="ts">
import type { ArchiveWorkFact } from '@/archive/contracts'
import { ArchiveStatus, ArchiveTechnicalId } from '@/components/archive/ui'

withDefaults(defineProps<{
  title: string
  eyebrow: string
  summary?: string
  status?: string
  facts?: ArchiveWorkFact[]
  technicalId?: string
  technicalLabel?: string
  to?: string
  actionLabel?: string
}>(), {
  summary: '',
  status: '',
  facts: () => [],
  technicalId: '',
  technicalLabel: '技术标识',
  to: '',
  actionLabel: '查看详情',
})
</script>

<template>
  <article class="archive-task-card" data-testid="archive-work-card">
    <div class="archive-task-card__top"><span class="archive-eyebrow">{{ eyebrow }}</span><ArchiveStatus v-if="status" :status="status" /></div>
    <h3 data-testid="archive-card-title">{{ title }}</h3>
    <p v-if="summary" class="archive-task-card__summary">{{ summary }}</p>
    <dl v-if="facts.length" class="archive-task-card__facts"><div v-for="fact in facts" :key="fact.label"><dt>{{ fact.label }}</dt><dd>{{ fact.value === null || fact.value === undefined || fact.value === '' ? '--' : fact.value }}</dd></div></dl>
    <footer><ArchiveTechnicalId v-if="technicalId" :label="technicalLabel" :value="technicalId" /><router-link v-if="to" :to="to">{{ actionLabel }} <span>→</span></router-link></footer>
  </article>
</template>

<style scoped>
.archive-task-card { display: flex; flex-direction: column; min-width: 0; min-height: 258px; padding: 19px 20px 16px; background: rgba(255,255,255,.25); border: 1px solid var(--archive-line); transition: background 160ms, border-color 160ms; }
.archive-task-card:hover { background: rgba(255,255,255,.42); border-color: rgba(165,111,53,.45); }
.archive-task-card__top { display: flex; align-items: center; justify-content: space-between; min-height: 24px; gap: 12px; }
.archive-task-card h3 { margin: 15px 0 9px; color: var(--archive-ink); font-size: 17px; font-weight: 500; letter-spacing: -.025em; line-height: 1.45; overflow-wrap: anywhere; }
.archive-task-card__summary { margin: 0 0 14px; color: var(--archive-muted); font-size: 11px; line-height: 1.7; overflow-wrap: anywhere; }
.archive-task-card__facts { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); margin: auto 0 14px; border-top: 1px solid var(--archive-line); }
.archive-task-card__facts > div { min-width: 0; padding: 10px 8px 5px 0; }
.archive-task-card__facts dt { color: var(--archive-muted); font-size: 8px; }
.archive-task-card__facts dd { margin: 5px 0 0; color: var(--archive-ink); font-size: 10px; line-height: 1.5; overflow-wrap: anywhere; }
.archive-task-card footer { display: flex; align-items: center; justify-content: space-between; min-height: 28px; padding-top: 11px; border-top: 1px solid var(--archive-line); gap: 10px; }
.archive-task-card footer > a { flex: 0 0 auto; margin-left: auto; color: var(--archive-accent); font-size: 9px; white-space: nowrap; }
.archive-task-card footer > a:hover { text-decoration: underline; }
.archive-task-card footer > a span { margin-left: 8px; }
@media (max-width: 520px) { .archive-task-card footer { align-items: flex-start; flex-direction: column; } .archive-task-card footer > a { margin-left: 0; } }
</style>
