<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'

import { getArchiveDirectoryEntry } from '@/archive/directory'
import { archiveModuleRegistry } from '@/archive/registry'
import { ArchiveModulePage, ArchiveTechnicalId } from '@/components/archive/ui'

const route = useRoute()
const moduleId = computed(() => String(route.params.moduleId || ''))
const entry = computed(() => getArchiveDirectoryEntry(moduleId.value))
const moduleComponent = computed(() => archiveModuleRegistry[moduleId.value])
</script>

<template>
  <div class="archive-module" data-testid="archive-module">
    <component :is="moduleComponent" v-if="moduleComponent && entry" :key="moduleId" :entry="entry" />
    <ArchiveModulePage
      v-else
      :title="entry?.title || '档案目录项不存在'"
      :kicker="entry?.english || 'ARCHIVE / MISSING MODULE'"
      :description="entry ? '该目录项尚未提供已注册的 Archive 页面。请检查对应业务域的 index.ts 默认导出。' : '当前地址没有对应的业务目录项，请从全量目录重新选择。'"
    >
      <section class="archive-module-missing" role="alert">
        <span class="archive-eyebrow">MODULE NOT REGISTERED</span>
        <h2>{{ entry ? '未找到已注册的 Archive 页面' : '无法识别这个模块地址' }}</h2>
        <p v-if="entry">模块键：<ArchiveTechnicalId label="模块键" :value="moduleId" /></p>
        <router-link class="archive-button archive-button--primary" to="/archive">返回今日工作 <span>→</span></router-link>
      </section>
    </ArchiveModulePage>
  </div>
</template>

<style scoped>
.archive-module { height: 100%; min-height: 0; }
.archive-module-missing { display: flex; align-items: flex-start; flex-direction: column; max-width: 760px; padding: 30px; background: rgba(255,255,255,.22); border: 1px solid var(--archive-line); gap: 16px; }
.archive-module-missing h2 { margin: 0; font-size: 24px; font-weight: 400; }
.archive-module-missing p { display: flex; align-items: center; margin: 0; color: var(--archive-muted); font-size: 11px; gap: 10px; }
</style>
