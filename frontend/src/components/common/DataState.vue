<script setup lang="ts">
withDefaults(defineProps<{
  loading?: boolean
  error?: string
  empty?: boolean
  emptyText?: string
  skeletonRows?: number
}>(), {
  loading: false,
  error: '',
  empty: false,
  emptyText: '暂无数据',
  skeletonRows: 5,
})

const emit = defineEmits<{ retry: [] }>()
</script>

<template>
  <div v-if="loading" class="state-skeleton" aria-busy="true">
    <el-skeleton animated :rows="skeletonRows" />
  </div>
  <el-result v-else-if="error" icon="error" title="数据加载失败" :sub-title="error">
    <template #extra>
      <el-button type="primary" @click="emit('retry')">重新加载</el-button>
    </template>
  </el-result>
  <el-empty v-else-if="empty" :description="emptyText" />
  <slot v-else />
</template>
