<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'

import ArchiveDirectory from '@/components/archive/ArchiveDirectory.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const directoryOpen = ref(false)
function handleKeyboard(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const editing = target?.matches('input, textarea, select, [contenteditable="true"]')
  if (event.key === 'Escape' && directoryOpen.value) {
    directoryOpen.value = false
    return
  }
  if (event.key === '/' && !editing) {
    event.preventDefault()
    directoryOpen.value = true
  }
}
onMounted(() => window.addEventListener('keydown', handleKeyboard))
onUnmounted(() => window.removeEventListener('keydown', handleKeyboard))
</script>

<template>
  <div class="archive-os">
    <header class="archive-topbar">
      <router-link to="/archive" class="archive-brand" aria-label="HAKIRA Archive OS 首页">
        <span class="archive-brand__sigil">H<span>·</span></span>
        <span><strong>HAKIRA</strong><small>SYNTHESIZE EVIDENCE</small><b>ARCHIVE OS</b></span>
      </router-link>
      <nav class="archive-nav" aria-label="Archive OS 全局导航">
        <router-link to="/archive" exact-active-class="is-active">今日工作</router-link>
        <router-link to="/archive/decisions" active-class="is-active">决策档案</router-link>
        <button data-testid="open-archive-directory" @click="directoryOpen = true"><span>⌕</span> ARCHIVE INDEX <kbd>/</kbd></button>
        <router-link to="/today">NOVA 2D <span>↗</span></router-link>
        <span class="archive-session"><i />{{ auth.username || 'USER' }} / AUTHORIZED</span>
      </nav>
    </header>
    <main class="archive-viewport"><router-view /></main>
    <footer class="archive-footer"><span><i />SESSION AUTHORIZED</span><span>REAL DATA / LOCALHOST:9000</span><span>HAKIRA LEDGER · ARCHIVE PROTOTYPE</span><span>2D FALLBACK AVAILABLE</span></footer>
    <ArchiveDirectory :open="directoryOpen" @close="directoryOpen = false" />
  </div>
</template>

<style scoped>
.archive-os { --archive-paper: #eeece7; --archive-paper-deep: #e4e1da; --archive-ink: #20231f; --archive-muted: #73766d; --archive-line: rgba(32, 35, 31, .18); --archive-accent: #a56f35; --archive-ready: #466a55; --archive-mono: "SFMono-Regular", Consolas, monospace; position: relative; display: grid; grid-template-rows: 86px minmax(0, 1fr) 36px; height: 100vh; min-height: 560px; overflow: hidden; color: var(--archive-ink); background: var(--archive-paper); font-family: var(--font-sans); }
.archive-os::before { position: absolute; inset: 0; z-index: 0; content: ""; pointer-events: none; background-image: linear-gradient(rgba(32,35,31,.025) 1px, transparent 1px), linear-gradient(90deg, rgba(32,35,31,.025) 1px, transparent 1px); background-size: 40px 40px; }
.archive-topbar { position: relative; z-index: 20; display: flex; align-items: center; justify-content: space-between; padding: 0 34px; border-bottom: 1px solid var(--archive-line); }
.archive-brand { display: flex; align-items: center; gap: 13px; }
.archive-brand__sigil { display: grid; width: 43px; height: 43px; place-items: center; color: var(--archive-paper); background: var(--archive-ink); font-family: var(--archive-mono); font-size: 22px; }
.archive-brand__sigil span { color: var(--archive-accent); }
.archive-brand > span:last-child { display: grid; grid-template-columns: auto auto; align-items: end; column-gap: 12px; }
.archive-brand strong { grid-column: 1; font-size: 19px; letter-spacing: .08em; }
.archive-brand small { grid-column: 1; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; letter-spacing: .12em; }
.archive-brand b { grid-row: 1 / 3; grid-column: 2; align-self: center; font-family: var(--archive-mono); font-size: 14px; font-weight: 400; letter-spacing: .12em; }
.archive-nav { display: flex; align-items: center; height: 100%; gap: 26px; }
.archive-nav > button, .archive-nav > a { display: flex; align-items: center; height: 100%; padding: 0; color: var(--archive-ink); background: transparent; border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 9px; letter-spacing: .05em; gap: 8px; }
.archive-nav > button:hover, .archive-nav > a:hover, .archive-nav > a.is-active { color: var(--archive-accent); }
.archive-nav kbd { padding: 2px 5px; color: var(--archive-muted); border: 1px solid var(--archive-line); font-size: 8px; }
.archive-session { display: flex; align-items: center; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; gap: 7px; }
.archive-session i, .archive-footer i { width: 5px; height: 5px; background: var(--archive-ready); border-radius: 50%; }
.archive-viewport { position: relative; z-index: 1; min-width: 0; min-height: 0; overflow: hidden; }
.archive-footer { position: relative; z-index: 2; display: flex; align-items: center; padding: 0 34px; color: var(--archive-muted); background: var(--archive-paper-deep); border-top: 1px solid var(--archive-line); font-family: var(--archive-mono); font-size: 7px; letter-spacing: .06em; gap: 24px; }
.archive-footer span { display: flex; align-items: center; gap: 6px; }
.archive-footer span:nth-child(3) { margin-left: auto; }
@media (max-width: 900px) { .archive-brand b, .archive-session, .archive-footer span:nth-child(3) { display: none; } .archive-nav { gap: 15px; } .archive-topbar, .archive-footer { padding-inline: 20px; } }
@media (max-width: 560px) { .archive-brand small, .archive-nav > a, .archive-nav kbd, .archive-footer span:not(:first-child) { display: none; } .archive-nav > button { font-size: 8px; } }
</style>
