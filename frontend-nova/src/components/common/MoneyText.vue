<script setup lang="ts">
import { computed } from 'vue'

import { formatAmount } from '@/utils/format'

const props = withDefaults(defineProps<{ value: string | number | null | undefined; signed?: boolean }>(), { signed: false })
const number = computed(() => Number(props.value ?? 0))
const text = computed(() => `${props.signed && number.value > 0 ? '+' : ''}${formatAmount(props.value)}`)
const tone = computed(() => props.signed ? number.value > 0 ? 'text-success' : number.value < 0 ? 'text-danger' : '' : '')
</script>

<template>
  <span class="mono" :class="tone">{{ text }}</span>
</template>
