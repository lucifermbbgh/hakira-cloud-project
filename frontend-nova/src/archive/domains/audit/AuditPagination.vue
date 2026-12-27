<script setup lang="ts">
import { computed } from 'vue'

const props = withDefaults(defineProps<{
  page: number
  size: number
  total: number
  loading?: boolean
  sizes?: number[]
}>(), {
  loading: false,
  sizes: () => [10, 20, 50, 100],
})

const emit = defineEmits<{ change: [page: number, size: number] }>()
const totalPages = computed(() => Math.max(1, Math.ceil(props.total / props.size)))
const visiblePages = computed(() => {
  const start = Math.max(1, Math.min(props.page - 2, totalPages.value - 4))
  const end = Math.min(totalPages.value, start + 4)
  return Array.from({ length: end - start + 1 }, (_, index) => start + index)
})

function changeSize(event: Event): void {
  emit('change', 1, Number((event.target as HTMLSelectElement).value))
}
</script>

<template>
  <nav v-if="total > 0" class="audit-pagination" aria-label="服务端分页">
    <span>共 {{ total.toLocaleString('zh-CN') }} 条 · 第 {{ page }} / {{ totalPages }} 页</span>
    <label>每页
      <select :value="size" :disabled="loading" aria-label="每页条数" @change="changeSize">
        <option v-for="option in sizes" :key="option" :value="option">{{ option }} 条</option>
      </select>
    </label>
    <div>
      <button type="button" :disabled="loading || page <= 1" aria-label="上一页" @click="emit('change', page - 1, size)">上一页</button>
      <button v-for="item in visiblePages" :key="item" type="button" :class="{ 'is-current': item === page }" :aria-current="item === page ? 'page' : undefined" :disabled="loading" @click="emit('change', item, size)">{{ item }}</button>
      <button data-testid="audit-next-page" type="button" :disabled="loading || page >= totalPages" aria-label="下一页" @click="emit('change', page + 1, size)">下一页</button>
    </div>
  </nav>
</template>

<style scoped>
.audit-pagination { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; padding-top: 16px; color: var(--archive-muted); font-size: 9px; gap: 14px; }
.audit-pagination label { display: inline-flex; align-items: center; gap: 7px; }
.audit-pagination select { padding: 6px 8px; color: var(--archive-ink); background: var(--archive-paper); border: 1px solid var(--archive-line); border-radius: 0; font-size: 10px; }
.audit-pagination > div { display: flex; flex-wrap: wrap; gap: 4px; }
.audit-pagination button { min-width: 30px; min-height: 30px; padding: 5px 8px; color: var(--archive-ink); background: transparent; border: 1px solid var(--archive-line); cursor: pointer; font-size: 9px; }
.audit-pagination button.is-current { color: var(--archive-paper); background: var(--archive-ink); border-color: var(--archive-ink); }
.audit-pagination button:disabled { opacity: .45; cursor: default; }
@media (max-width: 700px) { .audit-pagination { align-items: flex-start; flex-direction: column; } }
</style>
