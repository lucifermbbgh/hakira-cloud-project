<script setup lang="ts">
withDefaults(defineProps<{ index?: string; title?: string; subtitle?: string; flush?: boolean }>(), {
  index: '01', title: '', subtitle: '', flush: false,
})
</script>

<template>
  <section class="nova-panel">
    <header v-if="title || $slots.header" class="panel-header">
      <slot name="header">
        <div class="panel-heading">
          <span class="panel-index">{{ index }}</span>
          <span class="panel-title">{{ title }}</span>
          <span v-if="subtitle" class="panel-subtitle">{{ subtitle }}</span>
        </div>
      </slot>
      <slot name="extra" />
    </header>
    <div :class="flush ? 'panel-body--flush' : 'panel-body'">
      <slot />
    </div>
  </section>
</template>
