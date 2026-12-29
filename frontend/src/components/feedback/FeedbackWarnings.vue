<script setup lang="ts">
import { computed } from 'vue'

import { warningText } from '@/utils/feedbackFormat'

const props = withDefaults(defineProps<{ items: unknown[]; title?: string }>(), { title: '警告与限制' })
const warnings = computed(() => props.items.map(warningText))
</script>

<template>
  <section v-if="warnings.length" class="feedback-warnings" data-testid="feedback-warnings">
    <strong>{{ props.title }}</strong>
    <ul><li v-for="(warning, index) in warnings" :key="`${index}-${warning}`">{{ warning }}</li></ul>
  </section>
</template>

<style scoped>
.feedback-warnings { margin-top: 16px; padding: 12px 16px; border: 1px solid #ead7a4; border-radius: 8px; background: #fffaf0; color: #765a1d; font-size: 12px; line-height: 1.7; }
.feedback-warnings strong { display: block; margin-bottom: 5px; }
.feedback-warnings ul { margin: 0; padding-left: 18px; }
</style>
