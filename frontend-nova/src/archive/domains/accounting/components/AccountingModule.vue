<script setup lang="ts">
import { ArchiveModulePage } from '@/components/archive/ui'

defineProps<{
  moduleId: string
  title: string
  kicker: string
  description?: string
}>()
</script>

<template>
  <div class="accounting-module" data-testid="archive-domain-module" :data-module-id="moduleId">
    <ArchiveModulePage :title="title" :kicker="kicker" :description="description || ''">
      <template v-if="$slots.actions" #actions><slot name="actions" /></template>
      <slot />
    </ArchiveModulePage>
  </div>
</template>

<style>
@import '../accounting.css';
</style>
