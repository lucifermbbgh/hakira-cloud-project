<script setup lang="ts">
withDefaults(defineProps<{ label: string; value?: string | number; hint?: string; code?: string }>(), { value: '', hint: '', code: '' })
</script>

<template>
  <article class="metric-card">
    <div class="metric-label"><span>{{ label }}</span><span v-if="code">{{ code }}</span></div>
    <div class="metric-value"><slot>{{ value }}</slot></div>
    <div v-if="hint" class="metric-hint">{{ hint }}</div>
  </article>
</template>
