<script setup lang="ts">
withDefaults(defineProps<{ active: 'pre' | 'in' | 'post' }>(), { active: 'pre' })
</script>

<template>
  <nav class="human-journey" aria-label="交易评价阶段" data-testid="human-evaluation-journey">
    <router-link :class="{ 'is-active': active === 'pre' }" :to="{ name: 'QuantDecisions', query: { type: 'BUY' } }">
      <span>01 · 事前</span><strong>这次为什么买</strong><small>从买入档案阅读中文决策简报</small>
    </router-link>
    <i aria-hidden="true">→</i>
    <router-link :class="{ 'is-active': active === 'in' }" :to="{ name: 'QuantInFlight' }">
      <span>02 · 事中</span><strong>持仓现在怎么办</strong><small>按交易日检查处置、成交与复盘</small>
    </router-link>
    <i aria-hidden="true">→</i>
    <router-link :class="{ 'is-active': active === 'post' }" :to="{ name: 'QuantPostTrade' }">
      <span>03 · 事后</span><strong>一段时间做得怎样</strong><small>回答表现、归因、执行与经验四件事</small>
    </router-link>
  </nav>
</template>

<style scoped>
.human-journey { display: grid; grid-template-columns: 1fr auto 1fr auto 1fr; align-items: center; gap: 14px; margin-bottom: 18px; }
.human-journey > a { display: flex; flex-direction: column; gap: 5px; min-height: 92px; padding: 16px 20px; border: 1px solid var(--app-border); border-radius: 12px; background: #fff; transition: border-color .16s, box-shadow .16s; }
.human-journey > a:hover { border-color: #b9c8ef; box-shadow: 0 5px 18px rgba(33, 59, 112, .06); }
.human-journey > a.is-active { border-color: #9cb3f4; background: linear-gradient(135deg, #f5f7ff, #fff); box-shadow: inset 3px 0 #315efb; }
.human-journey span { color: #7284aa; font-size: 11px; font-weight: 650; }
.human-journey strong { color: #1c2b48; font-size: 16px; }
.human-journey small { color: var(--app-muted); font-size: 12px; line-height: 1.5; }
.human-journey > i { color: #b3bfd3; font-style: normal; }
@media (max-width: 900px) { .human-journey { grid-template-columns: 1fr; } .human-journey > i { display: none; } }
</style>
