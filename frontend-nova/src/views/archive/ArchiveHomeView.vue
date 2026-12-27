<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { buildDecisionArchive } from '@/archive/decisionArchive'
import type { ArchiveFile, ArchiveFileKind } from '@/archive/decisionArchive'
import { getDecisionEvidence } from '@/api/decision360'
import { getQuantDecisions } from '@/api/quant'
import ArchiveDossier from '@/components/archive/ArchiveDossier.vue'
import ArchiveRack from '@/components/archive/ArchiveRack.vue'
import { useRequest } from '@/composables/useRequest'

const route = useRoute()
const router = useRouter()
const decisionsState = useRequest(() => getQuantDecisions({ limit: 100 }))
const evidenceState = useRequest(getDecisionEvidence)
const selectedDecisionId = ref('')
const activeCategory = ref<ArchiveFileKind>('decision')
const dossierFile = ref<ArchiveFile>()
const selections = reactive<Record<ArchiveFileKind, number>>({ rule: 0, run: 0, decision: 0, order: 0, fill: 0 })
const columns = computed(() => buildDecisionArchive(decisionsState.data.value ?? [], evidenceState.data.value))
const activeColumn = computed(() => columns.value.find((column) => column.id === activeCategory.value))
const activeFile = computed(() => activeColumn.value?.files[selections[activeCategory.value] ?? 0])
const loading = computed(() => decisionsState.loading.value || evidenceState.loading.value)
const error = computed(() => decisionsState.error.value || evidenceState.error.value)
async function selectDecision(decisionId: string, updateRoute = true): Promise<void> {
  if (!decisionId) return
  selectedDecisionId.value = decisionId
  selections.order = 0
  selections.fill = 0
  if (updateRoute) void router.replace({ query: { decisionId } })
  await evidenceState.execute(decisionId)
}
async function load(): Promise<void> {
  const decisions = await decisionsState.execute()
  if (!decisions?.length) return
  const queryId = typeof route.query.decisionId === 'string' ? route.query.decisionId : ''
  const selected = decisions.find((item) => item.decisionId === queryId) ?? decisions.find((item) => item.status === 'CLOSED') ?? decisions[0]
  if (selected) {
    selections.decision = decisions.findIndex((item) => item.decisionId === selected.decisionId)
    await selectDecision(selected.decisionId, false)
  }
}
function selectFile(input: { kind: ArchiveFileKind; index: number }): void {
  activeCategory.value = input.kind
  selections[input.kind] = input.index
  if (input.kind === 'decision') {
    const decision = decisionsState.data.value?.[input.index]
    if (decision && decision.decisionId !== selectedDecisionId.value) void selectDecision(decision.decisionId)
  }
}
function selectCategory(kind: ArchiveFileKind): void {
  activeCategory.value = kind
}
function openDossier(): void {
  if (activeFile.value) dossierFile.value = activeFile.value
}
function handleEscape(event: KeyboardEvent): void {
  if (event.key === 'Escape' && dossierFile.value) dossierFile.value = undefined
}
onMounted(() => {
  window.addEventListener('keydown', handleEscape)
  void load()
})
onUnmounted(() => window.removeEventListener('keydown', handleEscape))
</script>

<template>
  <div class="archive-home" data-testid="archive-home">
    <div v-if="loading && !decisionsState.data.value" class="archive-loading"><span>HAKIRA / INTERNAL DATABASE</span><strong>正在读取真实决策档案</strong><i /></div>
    <div v-else-if="error && !decisionsState.data.value" class="archive-loading"><span>CONNECTION INTERRUPTED</span><strong>{{ error }}</strong><button @click="load">RECONNECT / 重新连接</button></div>
    <div v-else-if="!decisionsState.data.value?.length" class="archive-loading"><span>ARCHIVE EMPTY</span><strong>当前没有可归档的真实决策</strong></div>
    <template v-else>
      <div v-if="error" class="archive-inline-error"><span>关联证据读取失败：{{ error }}</span><button @click="selectedDecisionId && selectDecision(selectedDecisionId)">重试</button></div>
      <ArchiveRack :columns="columns" :active-category="activeCategory" :selections="selections" :active-file="activeFile" :loading="loading" @select="selectFile" @category="selectCategory" @access="openDossier" />
      <ArchiveDossier v-if="dossierFile" :file="dossierFile" @close="dossierFile = undefined" />
    </template>
  </div>
</template>

<style scoped>
.archive-home { position: relative; min-height: calc(100vh - 122px); }
.archive-loading { display: flex; align-items: center; justify-content: center; flex-direction: column; min-height: calc(100vh - 122px); color: var(--archive-ink); gap: 14px; }
.archive-loading > span { color: var(--archive-muted); font-family: var(--archive-mono); font-size: 8px; letter-spacing: .12em; }
.archive-loading > strong { font-size: 18px; font-weight: 400; }
.archive-loading > i { width: 160px; height: 1px; overflow: hidden; background: var(--archive-line); }
.archive-loading > i::after { display: block; width: 40%; height: 1px; content: ""; background: var(--archive-accent); animation: archive-load 1.2s ease-in-out infinite alternate; }
.archive-loading > button { padding: 10px 14px; color: var(--archive-paper); background: var(--archive-ink); border: 0; cursor: pointer; font-family: var(--archive-mono); font-size: 8px; }
@keyframes archive-load { from { transform: translateX(-100%); } to { transform: translateX(350%); } }
.archive-inline-error { position: absolute; top: 44px; right: 34px; left: 34px; z-index: 20; display: flex; justify-content: space-between; padding: 10px 12px; color: #7c3d30; background: #eee0d8; border: 1px solid #c8a89b; font-size: 10px; }
.archive-inline-error button { color: inherit; background: transparent; border: 0; cursor: pointer; }
@media (prefers-reduced-motion: reduce) { .archive-loading > i::after { animation: none; } }
</style>
