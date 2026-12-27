<script setup lang="ts">
import { ArchiveModulePage } from '@/components/archive/ui'

defineProps<{
  moduleId: string
  title: string
  kicker: string
  description: string
}>()
</script>

<template>
  <ArchiveModulePage
    :title="title"
    :kicker="kicker"
    :description="description"
    data-testid="archive-domain-module"
    :data-module-id="moduleId"
  >
    <template v-if="$slots.actions" #actions><slot name="actions" /></template>
    <slot />
  </ArchiveModulePage>
</template>
