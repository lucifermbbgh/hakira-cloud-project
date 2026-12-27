<script setup lang="ts">
withDefaults(defineProps<{
  title: string
  kicker: string
  description: string
}>(), {
  description: '',
})
</script>

<template>
  <div class="archive-module-page">
    <section class="archive-module-page__inner">
      <header class="archive-module-page__header">
        <div class="archive-module-page__heading">
          <span class="archive-eyebrow">{{ kicker }}</span>
          <h1>{{ title }}</h1>
          <p v-if="description">{{ description }}</p>
        </div>
        <div v-if="$slots.actions" class="archive-module-page__actions"><slot name="actions" /></div>
      </header>
      <div class="archive-module-page__content"><slot /></div>
    </section>
  </div>
</template>

<style scoped>
.archive-module-page { height: 100%; min-height: 0; overflow-x: hidden; overflow-y: auto; overscroll-behavior: contain; scrollbar-gutter: stable; }
.archive-module-page__inner { width: min(1480px, 100%); min-height: 100%; margin: 0 auto; padding: 32px 36px 56px; }
.archive-module-page__header { display: flex; align-items: flex-end; justify-content: space-between; padding-bottom: 24px; border-bottom: 1px solid var(--archive-ink); gap: 28px; }
.archive-module-page__heading { max-width: 820px; }
.archive-module-page__header h1 { margin: 10px 0 9px; font-size: clamp(30px, 3.2vw, 46px); font-weight: 400; letter-spacing: -.055em; line-height: 1.12; }
.archive-module-page__header p { margin: 0; color: var(--archive-muted); font-size: 12px; line-height: 1.75; }
.archive-module-page__actions { display: flex; align-items: center; flex-wrap: wrap; justify-content: flex-end; gap: 10px; }
.archive-module-page__content { display: flex; flex-direction: column; padding-top: 24px; gap: 22px; }
@media (max-width: 720px) { .archive-module-page__inner { padding: 24px 20px 40px; } .archive-module-page__header { align-items: flex-start; flex-direction: column; gap: 18px; } .archive-module-page__actions { justify-content: flex-start; } }
</style>
