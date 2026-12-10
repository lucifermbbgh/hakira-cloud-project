<script setup lang="ts">
import { computed } from 'vue'

import { formatAmount } from '@/utils/formatAmount'

const props = defineProps<{
  value: string | number | null | undefined
  signed?: boolean
}>()

const text = computed(() => formatAmount(props.value))
const tone = computed(() => {
  if (!props.signed || props.value === null || props.value === undefined) return ''
  const numeric = Number(props.value)
  if (numeric > 0) return 'money--positive'
  if (numeric < 0) return 'money--negative'
  return ''
})
</script>

<template>
  <span class="money-text" :class="tone">{{ text }}</span>
</template>
