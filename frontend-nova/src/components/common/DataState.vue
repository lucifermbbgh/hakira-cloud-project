<script setup lang="ts">
withDefaults(defineProps<{ loading?: boolean; error?: string; empty?: boolean; emptyText?: string; loadingText?: string }>(), {
  loading: false, error: '', empty: false, emptyText: '暂无数据', loadingText: '正在同步真实数据',
})
defineEmits<{ retry: [] }>()
</script>

<template>
  <div v-if="loading" class="data-state" role="status" data-testid="loading-state">
    <span class="data-state__icon">···</span>
    <span class="data-state__title">{{ loadingText }}</span>
    <span class="data-state__detail">REAL API / LOCALHOST:9000</span>
  </div>
  <div v-else-if="error" class="data-state data-state--error" role="alert" data-testid="error-state">
    <span class="data-state__icon">!</span>
    <span class="data-state__title">数据链路暂不可用</span>
    <span class="data-state__detail">{{ error }}</span>
    <el-button plain @click="$emit('retry')">重新连接</el-button>
  </div>
  <div v-else-if="empty" class="data-state" data-testid="empty-state">
    <span class="data-state__icon">∅</span>
    <span class="data-state__title">{{ emptyText }}</span>
    <span class="data-state__detail">当前查询没有返回记录，可调整筛选条件后重试。</span>
  </div>
  <slot v-else />
</template>
