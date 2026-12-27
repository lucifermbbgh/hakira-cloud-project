<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { archiveDomains, filterArchiveDirectory, originalArchiveRouteCount } from '@/archive/directory'
import type { ArchiveDirectoryEntry } from '@/archive/directory'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const query = ref('')
const searchInput = ref<HTMLInputElement>()
const filtered = computed(() => filterArchiveDirectory(query.value))
const groups = computed(() => archiveDomains.map((domain) => ({ ...domain, entries: filtered.value.filter((entry) => entry.domain === domain.id) })).filter((group) => group.entries.length))
function openEntry(entry: ArchiveDirectoryEntry): void {
  emit('close')
  void router.push(entry.route)
}
watch(() => props.open, async (open) => {
  if (open) {
    query.value = ''
    await nextTick()
    searchInput.value?.focus()
  }
})
</script>

<template>
  <div v-if="open" class="directory-backdrop" data-testid="archive-directory" @click.self="emit('close')">
    <section class="directory-dialog" role="dialog" aria-modal="true" aria-label="全量档案功能目录">
      <header class="directory-header">
        <div><span class="archive-eyebrow">HAKIRA / MASTER INDEX</span><h2>功能与档案目录</h2><p>{{ originalArchiveRouteCount }} 项原有能力与 2 个工作入口，统一在 Archive OS 中访问。</p></div>
        <button class="archive-icon-button" aria-label="关闭目录" @click="emit('close')">×</button>
      </header>
      <label class="directory-search"><span>SEARCH / 检索</span><input ref="searchInput" v-model="query" data-testid="archive-directory-search" placeholder="输入功能、路径或档案名称" /><kbd>/</kbd></label>
      <div class="directory-legend"><span><i class="is-ready" />WORKSPACE / 工作入口</span><span><i />MODULE / 业务能力</span><b>{{ filtered.length }} RESULTS</b></div>
      <div class="directory-content">
        <section v-for="group in groups" :key="group.id" class="directory-group">
          <header><span>{{ group.code }}</span><h3>{{ group.label }}</h3><small>{{ group.english }}</small><b>{{ group.entries.length.toString().padStart(2, '0') }}</b></header>
          <div class="directory-grid">
            <button v-for="entry in group.entries" :key="entry.id" class="directory-entry" @click="openEntry(entry)">
              <span class="directory-entry__top"><small>{{ entry.english }}</small><i :class="entry.kind === 'workspace' ? 'is-ready' : ''">{{ entry.kind === 'workspace' ? 'WORKSPACE' : 'MODULE' }}</i></span>
              <strong>{{ entry.title }}</strong><p>{{ entry.description }}</p><span class="directory-entry__path">{{ entry.sourcePath }}<b>→</b></span>
            </button>
          </div>
        </section>
        <div v-if="groups.length === 0" class="directory-empty">没有匹配的功能或档案，请更换检索词。</div>
      </div>
      <footer class="directory-footer"><span>真实业务数据 / GATEWAY 9000</span><span>32 项能力统一使用 Archive 模块路由</span><button @click="emit('close')">ESC / CLOSE</button></footer>
    </section>
  </div>
</template>

<style scoped>
.directory-backdrop { position: fixed; inset: 0; z-index: 100; display: grid; place-items: center; padding: 30px; background: rgba(31, 32, 29, .36); backdrop-filter: blur(12px); }
.directory-dialog { display: flex; flex-direction: column; width: min(1380px, 100%); max-height: calc(100vh - 60px); overflow: hidden; color: var(--archive-ink); background: var(--archive-paper); border: 1px solid rgba(31, 32, 29, .35); box-shadow: 0 30px 100px rgba(31, 32, 29, .25); }
.directory-header { display: flex; align-items: flex-start; justify-content: space-between; padding: 28px 32px 22px; border-bottom: 1px solid var(--archive-line); }
.directory-header h2 { margin: 8px 0 5px; font-size: 28px; font-weight: 500; letter-spacing: -.04em; }
.directory-header p { margin: 0; color: var(--archive-muted); font-size: 11px; }
.archive-icon-button { width: 36px; height: 36px; color: var(--archive-ink); background: transparent; border: 1px solid var(--archive-line); cursor: pointer; font-size: 24px; font-weight: 300; }
.directory-search { display: grid; grid-template-columns: 150px minmax(0, 1fr) 30px; align-items: center; margin: 20px 32px 12px; padding: 0 14px; background: var(--archive-paper-deep); border: 1px solid var(--archive-line); }
.directory-search > span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 9px; letter-spacing: .1em; }
.directory-search input { height: 46px; color: var(--archive-ink); background: transparent; border: 0; outline: 0; font-size: 13px; }
.directory-search kbd { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 11px; }
.directory-legend { display: flex; align-items: center; padding: 0 32px 16px; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; gap: 20px; }
.directory-legend span { display: flex; align-items: center; gap: 6px; }
.directory-legend i { width: 5px; height: 5px; background: var(--archive-muted); border-radius: 50%; }
.directory-legend i.is-ready { background: var(--archive-ready); }
.directory-legend b { margin-left: auto; font-weight: 400; }
.directory-content { overflow: auto; padding: 0 32px 28px; }
.directory-group { margin-top: 22px; }
.directory-group > header { display: flex; align-items: baseline; padding-bottom: 9px; border-bottom: 1px solid var(--archive-ink); gap: 10px; }
.directory-group > header > span { color: var(--archive-accent); font-family: var(--archive-mono); font-size: 9px; }
.directory-group h3 { margin: 0; font-size: 14px; font-weight: 600; }
.directory-group small { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; letter-spacing: .1em; }
.directory-group > header b { margin-left: auto; font-family: var(--archive-mono); font-size: 10px; font-weight: 400; }
.directory-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); }
.directory-entry { display: flex; align-items: stretch; flex-direction: column; min-height: 148px; padding: 16px; color: var(--archive-ink); text-align: left; background: transparent; border: 0; border-right: 1px solid var(--archive-line); border-bottom: 1px solid var(--archive-line); cursor: pointer; transition: background 160ms; }
.directory-entry:nth-child(3n) { border-right: 0; }
.directory-entry:hover { background: rgba(185, 130, 62, .08); }
.directory-entry__top { display: flex; align-items: center; justify-content: space-between; }
.directory-entry__top small { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; letter-spacing: .06em; }
.directory-entry__top i { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; font-style: normal; }
.directory-entry__top i.is-ready { color: var(--archive-ready); }
.directory-entry > strong { margin-top: 12px; font-size: 14px; font-weight: 500; }
.directory-entry p { margin: 7px 0 14px; color: var(--archive-muted); font-size: 10px; line-height: 1.6; }
.directory-entry__path { display: flex; justify-content: space-between; margin-top: auto; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.directory-entry__path b { color: var(--archive-accent); font-size: 14px; font-weight: 400; }
.directory-empty { padding: 70px; color: var(--archive-muted); text-align: center; }
.directory-footer { display: flex; align-items: center; padding: 14px 32px; color: var(--archive-muted); background: var(--archive-paper-deep); border-top: 1px solid var(--archive-line); font-family: var(--archive-mono); font-size: 8px; gap: 24px; }
.directory-footer button { margin-left: auto; color: var(--archive-ink); background: transparent; border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 8px; }
@media (max-width: 900px) { .directory-grid { grid-template-columns: repeat(2, 1fr); } .directory-entry:nth-child(3n) { border-right: 1px solid var(--archive-line); } .directory-entry:nth-child(2n) { border-right: 0; } }
@media (max-width: 620px) { .directory-backdrop { padding: 10px; } .directory-grid { grid-template-columns: 1fr; } .directory-entry { border-right: 0 !important; } .directory-header, .directory-content { padding-inline: 20px; } .directory-search { margin-inline: 20px; grid-template-columns: 1fr; } .directory-search > span, .directory-search kbd { display: none; } }
</style>
