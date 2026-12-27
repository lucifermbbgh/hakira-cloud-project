<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(defineProps<{
  page: number
  size: number
  total: number
  loading?: boolean
}>(), { loading: false })

const emit = defineEmits<{
  'update:page': [value: number]
  'update:size': [value: number]
  change: []
}>()

const pageCount = computed(() => Math.max(1, Math.ceil(props.total / props.size)))

function go(page: number): void {
  if (props.loading || page < 1 || page > pageCount.value || page === props.page) return
  emit('update:page', page)
  emit('change')
}

function resize(event: Event): void {
  emit('update:size', Number((event.target as HTMLSelectElement).value))
  emit('update:page', 1)
  emit('change')
}
</script>

<template>
  <nav class="accounting-pagination" aria-label="分页">
    <span>第 {{ page }} / {{ pageCount }} 页 · 共 {{ total }} 条</span>
    <label>每页
      <select :value="size" :disabled="loading" aria-label="每页条数" @change="resize">
        <option :value="10">10</option><option :value="20">20</option><option :value="50">50</option>
      </select> 条
    </label>
    <div>
      <button class="archive-button" type="button" :disabled="loading || page <= 1" @click="go(page - 1)">上一页</button>
      <button class="archive-button" type="button" :disabled="loading || page >= pageCount" @click="go(page + 1)">下一页</button>
    </div>
  </nav>
</template>
