<script setup lang="ts">
import type { ArchiveDirectoryEntry } from '@/archive/directory'
import { ArchiveModulePage } from '@/components/archive/ui'
import './styles.css'

defineProps<{ entry: ArchiveDirectoryEntry }>()
</script>

<template>
  <ArchiveModulePage :title="entry.title" :kicker="entry.english" :description="entry.description">
    <template v-if="$slots.actions" #actions><slot name="actions" /></template>
    <slot />
  </ArchiveModulePage>
</template>
