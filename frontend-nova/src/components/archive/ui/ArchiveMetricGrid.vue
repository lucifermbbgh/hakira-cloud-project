<script setup lang="ts">
withDefaults(defineProps<{ columns?: 2 | 3 | 4 | 5 }>(), { columns: 4 })
</script>

<template>
  <div class="archive-metric-grid" :class="`archive-metric-grid--${columns}`"><slot /></div>
</template>

<style scoped>
.archive-metric-grid { display: grid; border-top: 1px solid var(--archive-line); border-left: 1px solid var(--archive-line); }
.archive-metric-grid--2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.archive-metric-grid--3 { grid-template-columns: repeat(3, minmax(0, 1fr)); }
.archive-metric-grid--4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.archive-metric-grid--5 { grid-template-columns: repeat(5, minmax(0, 1fr)); }
@media (max-width: 1050px) { .archive-metric-grid--4, .archive-metric-grid--5 { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 620px) { .archive-metric-grid--3, .archive-metric-grid--4, .archive-metric-grid--5 { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
</style>
