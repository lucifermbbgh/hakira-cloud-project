<script setup lang="ts">
const props = withDefaults(defineProps<{
  modelValue: string
  loading?: boolean
  submitText?: string
}>(), {
  loading: false,
  submitText: '读取期间档案',
})

const emit = defineEmits<{
  'update:modelValue': [value: string]
  submit: []
}>()

function update(event: Event): void {
  const value = (event.target as HTMLInputElement).value
  if (value) emit('update:modelValue', value.replace('-', ''))
}

function monthValue(): string {
  return props.modelValue.length === 6 ? `${props.modelValue.slice(0, 4)}-${props.modelValue.slice(4)}` : ''
}
</script>

<template>
  <form class="accounting-filter" @submit.prevent="emit('submit')">
    <label class="accounting-field">
      <span>会计期间</span>
      <input type="month" :value="monthValue()" required aria-label="会计期间" @input="update">
    </label>
    <slot />
    <button class="archive-button archive-button--primary" type="submit" :disabled="loading">{{ loading ? '读取中…' : submitText }}</button>
    <small>默认期间 2026-12，可切换查询真实数据</small>
  </form>
</template>
