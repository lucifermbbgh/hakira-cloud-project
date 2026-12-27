<script setup lang="ts">
import { computed } from 'vue'

import { visibleArchiveWindow } from '@/archive/decisionArchive'
import type { ArchiveColumn, ArchiveFile, ArchiveFileKind } from '@/archive/decisionArchive'

const props = defineProps<{ columns: ArchiveColumn[]; activeCategory: ArchiveFileKind; selections: Record<ArchiveFileKind, number>; activeFile?: ArchiveFile; loading?: boolean }>()
const emit = defineEmits<{ select: [{ kind: ArchiveFileKind; index: number }]; category: [ArchiveFileKind]; access: [] }>()
const activeColumn = computed(() => props.columns.find((column) => column.id === props.activeCategory))
function select(kind: ArchiveFileKind, index: number): void {
  emit('select', { kind, index })
}
function moveCategory(direction: number): void {
  const current = props.columns.findIndex((column) => column.id === props.activeCategory)
  const next = (current + direction + props.columns.length) % props.columns.length
  const column = props.columns[next]
  if (column) emit('category', column.id)
}
function moveFile(direction: number): void {
  const column = activeColumn.value
  if (!column?.files.length) return
  const current = props.selections[column.id] ?? 0
  const index = (current + direction + column.files.length) % column.files.length
  select(column.id, index)
}
function handleKeydown(event: KeyboardEvent): void {
  if (event.key === 'ArrowLeft') { event.preventDefault(); moveCategory(-1) }
  if (event.key === 'ArrowRight') { event.preventDefault(); moveCategory(1) }
  if (event.key === 'ArrowUp') { event.preventDefault(); moveFile(-1) }
  if (event.key === 'ArrowDown') { event.preventDefault(); moveFile(1) }
  if (event.key === 'Enter' && event.target === event.currentTarget && props.activeFile) { event.preventDefault(); emit('access') }
}
</script>

<template>
  <div class="rack-stage" tabindex="0" data-testid="archive-rack" @keydown="handleKeydown">
    <div class="rack-coordinate rack-coordinate--top"><span>INTERNAL DATABASE / DECISION EVIDENCE</span><span>05 COLLECTIONS / REAL RECORDS</span></div>
    <div class="rack-perspective" aria-label="真实业务档案阵列">
      <div class="rack-grid">
        <section v-for="column in columns" :key="column.id" class="rack-column" :class="{ 'is-active': activeCategory === column.id }">
          <header><span>{{ column.code }}</span><strong>{{ column.label }}</strong><small>{{ column.english }}</small><b>{{ column.files.length.toString().padStart(2, '0') }}</b></header>
          <div class="rack-lane">
            <button v-for="file in visibleArchiveWindow(column.files, selections[column.id] ?? 0)" :key="file.id" class="file-slab" :class="{ 'is-selected': activeFile?.id === file.id && activeCategory === column.id }" :aria-label="`${column.label}档案 ${file.title}`" @click="select(column.id, column.files.findIndex((item) => item.id === file.id))" @dblclick="activeFile?.id === file.id && emit('access')">
              <span class="file-slab__face"><small>{{ file.title }}</small><i>{{ file.status || 'RECORD' }}</i></span>
              <span class="file-slab__edge" />
            </button>
            <div v-if="column.files.length === 0" class="rack-empty">NO LINKED RECORDS</div>
          </div>
          <footer><span>{{ column.files.length ? `${(selections[column.id] ?? 0) + 1} / ${column.files.length}` : '0 / 0' }}</span><i /></footer>
        </section>
      </div>
    </div>

    <section v-if="activeFile" class="archive-selection">
      <div class="archive-selection__meta"><span>SELECTED / {{ activeFile.kind.toUpperCase() }}</span><b>{{ activeFile.status || 'RECORD' }}</b></div>
      <h1>{{ activeFile.title }}</h1>
      <div class="archive-selection__id" data-testid="archive-selected-id">{{ activeFile.id }}</div>
      <p>{{ activeFile.summary || activeFile.subtitle }}</p>
      <dl><div><dt>COLLECTION</dt><dd>{{ activeColumn?.english }}</dd></div><div><dt>RECORD DATE</dt><dd>{{ activeFile.date || '--' }}</dd></div><div><dt>REFERENCE</dt><dd>{{ activeFile.subtitle }}</dd></div></dl>
      <button class="access-file" data-testid="access-archive-file" :disabled="loading" @click="emit('access')">ACCESS FILE <span>→</span></button>
    </section>

    <div class="rack-controls">
      <div><button aria-label="上一列" @click="moveCategory(-1)">←</button><span>COLLECTION</span><button aria-label="下一列" @click="moveCategory(1)">→</button></div>
      <div><button aria-label="上一份档案" @click="moveFile(-1)">↑</button><span>RECORD</span><button aria-label="下一份档案" @click="moveFile(1)">↓</button></div>
      <p>方向键选择 / ENTER 读取 / 点击档案定位</p>
    </div>
    <div class="rack-coordinate rack-coordinate--bottom"><span>ARCHIVE / SELECT</span><span>{{ activeColumn?.code }} — {{ activeColumn?.english }}</span></div>
  </div>
</template>

<style scoped>
.rack-stage { position: relative; display: grid; grid-template-columns: minmax(0, 1fr) 340px; gap: 20px; height: 100%; min-height: 0; padding: 52px 34px 70px; overflow: hidden; outline: none; }
.rack-stage:focus-visible { box-shadow: 0 0 0 2px var(--archive-accent) inset; }
.rack-coordinate { position: absolute; right: 34px; left: 34px; z-index: 4; display: flex; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; letter-spacing: .1em; }
.rack-coordinate--top { top: 22px; }
.rack-coordinate--bottom { bottom: 20px; }
.rack-perspective { position: relative; grid-column: 1; min-width: 0; height: 100%; }
.rack-grid { display: grid; grid-template-columns: repeat(5, minmax(90px, 1fr)); width: 100%; height: 100%; margin: 0; padding: 20px 0 24px; gap: 16px; }
.rack-column { position: relative; display: flex; flex-direction: column; min-width: 0; padding: 0 10px; }
.rack-column:nth-child(1) { padding-top: 72px; }
.rack-column:nth-child(2) { padding-top: 52px; }
.rack-column:nth-child(3) { padding-top: 32px; }
.rack-column:nth-child(4) { padding-top: 12px; }
.rack-column > header { display: grid; grid-template-columns: 20px auto 1fr auto; align-items: baseline; min-height: 34px; padding: 0 4px 8px; border-bottom: 1px solid var(--archive-line); gap: 6px; }
.rack-column > header span { color: var(--archive-accent); font-family: var(--archive-mono); font-size: 8px; }
.rack-column > header strong { font-size: 12px; font-weight: 500; }
.rack-column > header small { overflow: hidden; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 6px; text-overflow: ellipsis; white-space: nowrap; }
.rack-column > header b { font-family: var(--archive-mono); font-size: 8px; font-weight: 400; }
.rack-lane { display: flex; flex: 1; flex-direction: column; justify-content: center; padding: 14px 0; gap: 12px; }
.file-slab { position: relative; display: block; width: 100%; height: 46px; flex: 0 0 46px; padding: 0; color: var(--archive-ink); background: rgba(249,248,244,.78); border: 1px solid rgba(32,35,31,.2); cursor: pointer; transition: background 200ms, border-color 200ms, box-shadow 200ms; }
.file-slab__face { position: absolute; inset: 0; display: flex; align-items: center; justify-content: space-between; padding: 0 9px; overflow: hidden; background: linear-gradient(100deg, rgba(255,255,255,.65), rgba(213,211,203,.32)); clip-path: polygon(6% 0, 100% 0, 94% 100%, 0 100%); pointer-events: none; }
.file-slab__face small { max-width: 75%; overflow: hidden; font-family: var(--archive-mono); font-size: 6px; text-overflow: ellipsis; white-space: nowrap; }
.file-slab__face i { width: 4px; height: 4px; overflow: hidden; color: transparent; background: var(--archive-muted); border-radius: 50%; font-size: 0; }
.file-slab__edge { position: absolute; right: -5px; bottom: -5px; left: 4px; height: 5px; background: #c9c6bd; clip-path: polygon(6% 0, 100% 0, 94% 100%, 0 100%); pointer-events: none; }
.file-slab:hover { border-color: var(--archive-accent); box-shadow: 0 8px 18px rgba(71,55,33,.08); }
.file-slab.is-selected { background: #f6f0e5; border-color: var(--archive-accent); box-shadow: 8px 10px 0 rgba(165,111,53,.08), 0 14px 25px rgba(71,55,33,.12); }
.file-slab.is-selected .file-slab__face { background: linear-gradient(100deg, #faf7f0, #e8d8bd); }
.file-slab.is-selected .file-slab__face i { background: var(--archive-accent); }
.rack-empty { padding: 20px 4px; color: var(--archive-muted); text-align: center; font-family: var(--archive-mono); font-size: 7px; }
.rack-column > footer { display: flex; align-items: center; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; }
.rack-column > footer i { width: 40%; height: 1px; background: var(--archive-line); }
.rack-column.is-active > header { border-color: var(--archive-accent); }
.archive-selection { position: relative; grid-column: 2; align-self: center; width: 100%; padding: 18px 20px 20px; background: var(--archive-paper); border: 1px solid var(--archive-line); box-shadow: 12px 16px 0 rgba(32,35,31,.035); }
.archive-selection__meta { display: flex; align-items: center; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; letter-spacing: .08em; }
.archive-selection__meta b { color: var(--archive-accent); font-weight: 400; }
.archive-selection h1 { margin: 18px 0 6px; font-size: clamp(24px, 3vw, 42px); font-weight: 400; letter-spacing: -.05em; }
.archive-selection__id { color: var(--archive-ink); font-family: var(--archive-mono); font-size: 10px; line-height: 1.6; overflow-wrap: anywhere; }
.archive-selection > p { min-height: 34px; margin: 12px 0 18px; color: var(--archive-muted); font-size: 10px; line-height: 1.6; }
.archive-selection dl { margin: 0 0 20px; border-top: 1px solid var(--archive-line); }
.archive-selection dl > div { display: grid; grid-template-columns: 100px minmax(0, 1fr); padding: 8px 0; border-bottom: 1px solid var(--archive-line); }
.archive-selection dt { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; }
.archive-selection dd { margin: 0; overflow: hidden; font-family: var(--archive-mono); font-size: 8px; text-overflow: ellipsis; white-space: nowrap; }
.access-file { display: flex; align-items: center; justify-content: space-between; width: 100%; height: 44px; padding: 0 16px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 9px; letter-spacing: .06em; }
.access-file:hover { background: var(--archive-accent); }
.access-file:disabled { opacity: .45; cursor: wait; }
.access-file span { font-size: 17px; }
.rack-controls { position: absolute; bottom: 44px; left: 34px; z-index: 8; display: flex; align-items: center; gap: 20px; }
.rack-controls > div { display: flex; align-items: center; border: 1px solid var(--archive-line); }
.rack-controls button { width: 32px; height: 30px; color: var(--archive-ink); background: transparent; border: 0; cursor: pointer; }
.rack-controls button:hover { color: var(--archive-accent); background: rgba(165,111,53,.06); }
.rack-controls span { padding: 0 8px; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; }
.rack-controls p { color: var(--archive-muted); font-size: 8px; }
@media (max-width: 1300px) { .rack-stage { grid-template-columns: minmax(0, 1fr) 310px; padding-inline: 24px; gap: 14px; } .rack-grid { gap: 10px; } .rack-controls { left: 24px; } }
@media (max-width: 1000px) { .rack-stage { grid-template-columns: minmax(0, 1fr) 280px; gap: 12px; } .rack-grid { gap: 8px; } .rack-column { padding-inline: 4px; } .archive-selection { padding: 16px; } .archive-selection h1 { font-size: 27px; } }
@media (max-width: 720px) { .rack-stage { display: block; padding: 52px 20px 30px; overflow-y: auto; } .rack-perspective { height: 360px; opacity: .5; } .archive-selection { width: 100%; margin-top: 16px; } .rack-controls { position: relative; bottom: auto; left: auto; margin-top: 16px; gap: 8px; } .rack-controls p, .rack-coordinate--bottom { display: none; } .rack-coordinate { right: 20px; left: 20px; } }
@media (prefers-reduced-motion: reduce) { .file-slab { transition: none; } }
</style>
