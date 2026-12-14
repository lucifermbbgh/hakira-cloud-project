<script setup lang="ts">
defineProps<{
  page: number
  size: number
  total: number
  loading?: boolean
}>()

const emit = defineEmits<{
  'update:page': [value: number]
  'update:size': [value: number]
  change: []
}>()

function changePage(page: number): void {
  emit('update:page', page)
  emit('change')
}

function changeSize(size: number): void {
  emit('update:size', size)
  emit('update:page', 1)
  emit('change')
}
</script>

<template>
  <div class="pagination-bar">
    <el-pagination
      :current-page="page"
      :page-size="size"
      :page-sizes="[10, 20, 50, 100]"
      :total="total"
      :disabled="loading"
      layout="total, sizes, prev, pager, next, jumper"
      background
      @current-change="changePage"
      @size-change="changeSize"
    />
  </div>
</template>
