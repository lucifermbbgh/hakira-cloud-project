<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'

import { getArchiveDirectoryEntry } from '@/archive/directory'

const route = useRoute()
const entry = computed(() => getArchiveDirectoryEntry(String(route.params.moduleId)))
const mainUrl = computed(() => entry.value ? `http://localhost:5173${entry.value.sourcePath}` : 'http://localhost:5173')
</script>

<template>
  <div class="module-stage" data-testid="archive-module">
    <template v-if="entry">
      <div class="module-coordinate"><span>ARCHIVE MIGRATION / {{ entry.domain.toUpperCase() }}</span><b>02</b></div>
      <section class="module-sheet">
        <div class="module-sheet__index"><span>MASTER INDEX</span><strong>{{ entry.id.toUpperCase() }}</strong><small>QUEUED FOR ARCHIVE MIGRATION</small></div>
        <div class="module-sheet__body"><span class="archive-eyebrow">{{ entry.english }}</span><h1>{{ entry.title }}</h1><p>{{ entry.description }}</p><dl><div><dt>现有工作区</dt><dd>{{ entry.sourcePath }}</dd></div><div><dt>迁移状态</dt><dd>目录已登记 / 等待业务域改造</dd></div><div><dt>数据策略</dt><dd>接入时仅使用真实网关响应</dd></div></dl><div class="module-actions"><a :href="mainUrl" target="_blank" rel="noopener">打开现有工作台 <span>↗</span></a><router-link to="/archive">返回 Decision Archive</router-link></div></div>
      </section>
      <div class="module-note">当前页面用于承接全量目录，后续业务域改造将在此接入真实档案索引、详情与工作台。</div>
    </template>
    <section v-else class="module-sheet"><div class="module-sheet__body"><h1>档案目录项不存在</h1><router-link to="/archive">返回 Archive OS</router-link></div></section>
  </div>
</template>

<style scoped>
.module-stage { position: relative; display: grid; place-items: center; min-height: calc(100vh - 122px); padding: 50px; }
.module-coordinate { position: absolute; top: 28px; right: 34px; left: 34px; display: flex; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.module-coordinate b { color: var(--archive-accent); font-weight: 400; }
.module-sheet { display: grid; grid-template-columns: 280px minmax(0, 660px); width: min(940px, 100%); min-height: 440px; background: rgba(255,255,255,.28); border: 1px solid var(--archive-line); box-shadow: 18px 22px 0 rgba(32,35,31,.035); }
.module-sheet__index { display: flex; flex-direction: column; padding: 32px; background: var(--archive-paper-deep); border-right: 1px solid var(--archive-line); }
.module-sheet__index span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.module-sheet__index strong { margin-top: 40px; font-family: var(--archive-mono); font-size: 15px; font-weight: 400; line-height: 1.7; overflow-wrap: anywhere; }
.module-sheet__index small { margin-top: auto; color: var(--archive-accent); font-family: var(--archive-mono); font-size: 8px; line-height: 1.6; }
.module-sheet__body { padding: 48px; }
.module-sheet h1 { margin: 18px 0 12px; font-size: 36px; font-weight: 400; letter-spacing: -.05em; }
.module-sheet p { color: var(--archive-muted); font-size: 13px; }
.module-sheet dl { margin: 36px 0; border-top: 1px solid var(--archive-line); }
.module-sheet dl > div { display: grid; grid-template-columns: 120px 1fr; padding: 12px 0; border-bottom: 1px solid var(--archive-line); font-size: 11px; }
.module-sheet dt { color: var(--archive-muted); }
.module-sheet dd { margin: 0; font-family: var(--archive-mono); }
.module-actions { display: flex; align-items: center; gap: 22px; }
.module-actions a:first-child { padding: 13px 16px; color: var(--archive-paper); background: var(--archive-ink); font-size: 11px; }
.module-actions a:first-child span { margin-left: 30px; }
.module-actions a:last-child { color: var(--archive-muted); font-size: 11px; }
.module-note { position: absolute; right: 34px; bottom: 24px; left: 34px; color: var(--archive-muted); text-align: center; font-size: 9px; }
@media (max-width: 700px) { .module-sheet { grid-template-columns: 1fr; } .module-sheet__index { min-height: 140px; border-right: 0; border-bottom: 1px solid var(--archive-line); } .module-sheet__index strong { margin-top: 18px; } .module-sheet__index small { margin-top: 20px; } .module-sheet__body { padding: 28px; } }
</style>
