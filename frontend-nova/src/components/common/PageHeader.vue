<script setup lang="ts">
defineProps<{ kicker: string; title: string; description: string }>()
</script>

<template>
  <header class="page-header nova-enter">
    <div>
      <div class="kicker">{{ kicker }}</div>
      <h1>{{ title }}</h1>
      <p>{{ description }}</p>
    </div>
    <div class="page-header__actions"><slot /></div>
  </header>
</template>

<style scoped>
.page-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  min-height: 98px;
  padding: 8px 2px 4px;
  gap: 24px;
}
h1 {
  margin: 9px 0 0;
  color: var(--text-primary);
  font-size: clamp(25px, 2.6vw, 38px);
  font-weight: 500;
  letter-spacing: -.04em;
}
p {
  max-width: 760px;
  margin: 9px 0 0;
  color: var(--text-secondary);
  font-size: 12px;
  line-height: 1.7;
}
.page-header__actions {
  display: flex;
  align-items: center;
  flex-shrink: 0;
  gap: 10px;
}
@media (max-width: 760px) {
  .page-header { align-items: flex-start; flex-direction: column; }
}
</style>
