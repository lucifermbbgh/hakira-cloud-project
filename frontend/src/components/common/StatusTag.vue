<script setup lang="ts">
import { computed } from 'vue'

import { statusLabel, statusType } from '@/utils/statusMaps'

const props = defineProps<{ status: string | null | undefined }>()
const label = computed(() => statusLabel(props.status))
const type = computed(() => statusType(props.status))
</script>

<template>
  <el-tag :type="type" effect="light">{{ label }}</el-tag>
</template>
