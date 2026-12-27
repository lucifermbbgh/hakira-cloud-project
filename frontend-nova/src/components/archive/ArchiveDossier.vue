<script setup lang="ts">
import { computed } from 'vue'

import { archiveFileFields, archiveFileRoute } from '@/archive/decisionArchive'
import type { ArchiveFile } from '@/archive/decisionArchive'

const props = defineProps<{ file: ArchiveFile }>()
const emit = defineEmits<{ close: [] }>()
const fields = computed(() => archiveFileFields(props.file))
const workbenchRoute = computed(() => archiveFileRoute(props.file))
</script>

<template>
  <section class="dossier" data-testid="archive-dossier">
    <div class="dossier-topline"><button data-testid="close-archive-dossier" @click="emit('close')">← ARCHIVE OVERVIEW <kbd>ESC</kbd></button><span>FILE / {{ file.kind.toUpperCase() }}</span></div>
    <div class="dossier-layout">
      <div class="dossier-object">
        <div class="dossier-file-model" aria-hidden="true"><div class="dossier-file-model__cover"><span>HAKIRA / ARCHIVE</span><b>{{ file.title }}</b><i>{{ file.status }}</i><div class="model-rule" /><small>EVIDENCE RECORD · {{ file.kind.toUpperCase() }}</small></div><div class="dossier-file-model__back" /></div>
        <div class="dossier-object__caption"><span>NO. {{ file.id.slice(-8).toUpperCase() }}</span><small>DOM 2.5D RECORD MODEL</small></div>
      </div>
      <div class="dossier-content">
        <header><span class="archive-eyebrow">{{ file.kind.toUpperCase() }} / VERIFIED SOURCE RECORD</span><h1>{{ file.title }}</h1><div class="dossier-id">{{ file.id }}</div><p>{{ file.summary || file.subtitle }}</p></header>
        <div class="dossier-status"><span>STATUS <b>{{ file.status || 'RECORD' }}</b></span><span>DATE <b>{{ file.date || '--' }}</b></span><span>REFERENCE <b>{{ file.subtitle }}</b></span></div>
        <div class="dossier-tabs"><button>01&nbsp;&nbsp; 概述 / OVERVIEW</button><span>SOURCE FIELDS {{ fields.length.toString().padStart(2, '0') }}</span></div>
        <dl class="dossier-fields"><div v-for="field in fields" :key="field.label"><dt>{{ field.label }}</dt><dd>{{ field.value }}</dd></div></dl>
        <div class="dossier-actions"><router-link v-if="workbenchRoute" :to="workbenchRoute" class="dossier-primary" data-testid="open-archive-workbench">OPEN WORKBENCH <span>→</span></router-link><span v-else>此记录由所选决策的真实证据链生成</span><button @click="emit('close')">RETURN TO ARCHIVE</button></div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.dossier { position: absolute; inset: 0; z-index: 30; overflow-x: hidden; overflow-y: auto; overscroll-behavior: contain; scrollbar-gutter: stable; color: var(--archive-ink); background: var(--archive-paper); animation: dossier-enter 200ms ease-out; }
@keyframes dossier-enter { from { opacity: 0; } to { opacity: 1; } }
.dossier-topline { position: sticky; top: 0; z-index: 10; display: flex; align-items: center; justify-content: space-between; height: 54px; padding: 0 34px; background: var(--archive-paper); border-bottom: 1px solid var(--archive-line); }
.dossier-topline button { color: var(--archive-ink); background: transparent; border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 8px; }
.dossier-topline kbd { margin-left: 10px; padding: 2px 4px; color: var(--archive-muted); border: 1px solid var(--archive-line); font-size: 7px; }
.dossier-topline > span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.dossier-layout { display: grid; grid-template-columns: minmax(360px, .9fr) minmax(480px, 1.1fr); align-items: start; min-height: calc(100% - 54px); }
.dossier-object { position: sticky; top: 54px; display: grid; place-items: center; align-self: start; height: calc(100vh - 176px); min-height: 440px; overflow: hidden; background: var(--archive-paper-deep); border-right: 1px solid var(--archive-line); perspective: 1100px; }
.dossier-object::before { position: absolute; inset: 0; content: ""; background-image: linear-gradient(var(--archive-line) 1px, transparent 1px), linear-gradient(90deg, var(--archive-line) 1px, transparent 1px); background-size: 52px 52px; opacity: .2; }
.dossier-file-model { position: relative; width: min(64%, 390px); aspect-ratio: .74; transform: rotateY(-18deg) rotateX(8deg) rotateZ(-4deg); transform-style: preserve-3d; }
.dossier-file-model__cover { position: absolute; inset: 0; z-index: 2; display: flex; flex-direction: column; padding: 26px; background: linear-gradient(135deg, #f7f5ef, #d8d4ca); border: 1px solid rgba(32,35,31,.3); box-shadow: 28px 34px 55px rgba(32,35,31,.16); transform: translateZ(24px); }
.dossier-file-model__cover > span { font-family: var(--archive-mono); font-size: 8px; letter-spacing: .08em; }
.dossier-file-model__cover > b { margin-top: 56px; font-family: var(--archive-mono); font-size: 12px; font-weight: 400; line-height: 1.7; overflow-wrap: anywhere; }
.dossier-file-model__cover > i { align-self: flex-start; margin-top: 14px; padding: 4px 6px; color: var(--archive-paper); background: var(--archive-ink); font-family: var(--archive-mono); font-size: 8px; font-style: normal; }
.model-rule { width: 1px; height: 34%; margin-top: 24px; background: var(--archive-accent); }
.dossier-file-model__cover > small { margin-top: auto; font-family: var(--archive-mono); font-size: 7px; }
.dossier-file-model__back { position: absolute; inset: 8px -12px -12px 8px; background: #aaa69b; border: 1px solid rgba(32,35,31,.25); transform: translateZ(-8px); }
.dossier-object__caption { position: absolute; right: 26px; bottom: 22px; left: 26px; display: flex; justify-content: space-between; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; }
.dossier-content { padding: 34px clamp(28px, 4vw, 58px); }
.dossier-content h1 { margin: 15px 0 7px; font-size: clamp(28px, 3vw, 44px); font-weight: 400; letter-spacing: -.05em; }
.dossier-id { font-family: var(--archive-mono); font-size: 10px; overflow-wrap: anywhere; }
.dossier-content header > p { margin: 14px 0 0; color: var(--archive-muted); font-size: 11px; line-height: 1.7; }
.dossier-status { display: grid; grid-template-columns: .7fr 1fr 1.3fr; margin-top: 26px; border-top: 1px solid var(--archive-ink); border-bottom: 1px solid var(--archive-line); }
.dossier-status > span { display: flex; flex-direction: column; padding: 12px 8px 12px 0; color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; gap: 6px; }
.dossier-status b { overflow: hidden; color: var(--archive-ink); font-size: 9px; font-weight: 400; text-overflow: ellipsis; white-space: nowrap; }
.dossier-tabs { display: flex; align-items: center; justify-content: space-between; margin-top: 20px; border-bottom: 1px solid var(--archive-line); }
.dossier-tabs button { padding: 10px 0; color: var(--archive-ink); background: transparent; border: 0; border-bottom: 2px solid var(--archive-accent); font-size: 10px; }
.dossier-tabs span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 7px; }
.dossier-fields { margin: 0; overflow: visible; }
.dossier-fields > div { display: grid; grid-template-columns: 140px minmax(0, 1fr); padding: 10px 0; border-bottom: 1px solid var(--archive-line); }
.dossier-fields dt { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; }
.dossier-fields dd { margin: 0; font-family: var(--archive-mono); font-size: 9px; line-height: 1.55; overflow-wrap: anywhere; }
.dossier-actions { display: flex; align-items: center; margin-top: 22px; gap: 18px; }
.dossier-primary { display: flex; align-items: center; justify-content: space-between; min-width: 210px; padding: 13px 16px; color: var(--archive-paper); background: var(--archive-ink); font-family: var(--archive-mono); font-size: 8px; }
.dossier-primary:hover { background: var(--archive-accent); }
.dossier-actions > span { color: var(--archive-muted); font-size: 9px; }
.dossier-actions > button { margin-left: auto; color: var(--archive-muted); background: transparent; border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 8px; }
@media (max-width: 900px) { .dossier-layout { grid-template-columns: 1fr; } .dossier-object { position: relative; top: auto; height: auto; min-height: 400px; border-right: 0; border-bottom: 1px solid var(--archive-line); } }
@media (prefers-reduced-motion: reduce) { .dossier { animation: none; } }
</style>
