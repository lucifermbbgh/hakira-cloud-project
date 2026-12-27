<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Aim, DataAnalysis, Files, Moon, Operation, Sunny, TrendCharts } from '@element-plus/icons-vue'

import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const themeStore = useThemeStore()
const navigation = [
  { path: '/today', label: '今日决策台', english: 'TODAY', code: '01', icon: Aim },
  { path: '/quant/research/catalog', label: '行业与指标', english: 'CATALOG', code: '02', icon: DataAnalysis },
  { path: '/quant/research/rules', label: '规则与参数', english: 'RULES', code: '03', icon: Operation },
  { path: '/quant/research/runs', label: '运行结果', english: 'RUNS', code: '04', icon: TrendCharts },
  { path: '/quant/research/decisions', label: '决策与复盘', english: 'DECISIONS', code: '05', icon: Files },
]
const title = computed(() => String(route.meta.title ?? 'NOVA'))
function logout(): void {
  auth.logout()
  void router.push({ name: 'NovaLogin' })
}
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <router-link to="/today" class="brand" aria-label="NOVA 今日决策台">
        <span class="brand__mark">N</span>
        <span class="brand__text"><strong>NOVA</strong><small>FINANCIAL INTELLIGENCE</small></span>
      </router-link>
      <div class="system-badge"><span class="live-dot" /><span>REAL GATEWAY</span><b>9000</b></div>
      <nav class="navigation" aria-label="主导航">
        <div class="navigation__caption">WORKSPACE / 工作区</div>
        <router-link v-for="item in navigation" :key="item.path" :to="item.path" class="navigation__item" :class="{ 'is-active': route.path === item.path || (item.path.includes('decisions') && route.name === 'NovaDecision360') }">
          <span class="navigation__code">{{ item.code }}</span>
          <el-icon class="navigation__icon"><component :is="item.icon" /></el-icon>
          <span class="navigation__label"><strong>{{ item.label }}</strong><small>{{ item.english }}</small></span>
          <span class="navigation__beam" />
        </router-link>
      </nav>
      <div class="sidebar__footer">
        <div class="prototype-label">INDEPENDENT PROTOTYPE</div>
        <div class="prototype-meta">2D EXPERIENCE / V1.0</div>
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div class="topbar__path"><span>NOVA</span><i>/</i><strong>{{ title }}</strong></div>
        <div class="topbar__right">
          <router-link to="/archive" class="archive-os-link" data-testid="open-archive-os">ARCHIVE OS <span>↗</span></router-link>
          <span class="read-only-badge">READ ONLY</span>
          <button class="theme-toggle" :aria-label="themeStore.theme === 'dark' ? '切换到浅色主题' : '切换到深色主题'" data-testid="theme-toggle" @click="themeStore.toggleTheme">
            <el-icon><Sunny v-if="themeStore.theme === 'dark'" /><Moon v-else /></el-icon>
            <span>{{ themeStore.theme === 'dark' ? 'DARK' : 'LIGHT' }}</span>
          </button>
          <div class="user-chip"><span class="user-chip__avatar">{{ (auth.username || 'U').slice(0, 1).toUpperCase() }}</span><span>{{ auth.username || 'USER' }}</span></div>
          <button class="logout-button" @click="logout">退出</button>
        </div>
      </header>
      <main class="workspace__main"><router-view /></main>
    </div>
  </div>
</template>

<style scoped>
.app-shell { display: grid; grid-template-columns: 238px minmax(0, 1fr); min-height: 100vh; }
.sidebar { position: sticky; top: 0; z-index: 20; display: flex; flex-direction: column; height: 100vh; padding: 26px 18px 20px; background: color-mix(in srgb, var(--bg-void), transparent 5%); border-right: 1px solid var(--border-subtle); }
.brand { display: flex; align-items: center; padding: 0 8px; gap: 12px; }
.brand__mark { display: grid; width: 38px; height: 38px; place-items: center; color: var(--accent-ink); background: var(--accent-primary); clip-path: polygon(20% 0, 100% 0, 100% 80%, 80% 100%, 0 100%, 0 20%); font-family: var(--font-mono); font-size: 22px; font-weight: 800; box-shadow: 0 0 26px rgba(var(--accent-primary-rgb), .2); }
.brand__text { display: flex; flex-direction: column; }
.brand__text strong { font-size: 20px; font-weight: 600; letter-spacing: .2em; }
.brand__text small { margin-top: 3px; color: var(--text-muted); font-family: var(--font-mono); font-size: 7px; letter-spacing: .11em; }
.system-badge { display: flex; align-items: center; margin: 28px 8px 30px; padding: 9px 10px; color: var(--text-muted); background: var(--surface-glass); border: 1px solid var(--border-subtle); border-radius: 4px; font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; gap: 7px; }
.system-badge b { margin-left: auto; color: var(--success); font-weight: 500; }
.navigation { display: flex; flex-direction: column; gap: 6px; }
.navigation__caption { margin: 0 10px 10px; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .12em; }
.navigation__item { position: relative; display: grid; grid-template-columns: 22px 24px minmax(0, 1fr); align-items: center; min-height: 62px; padding: 9px 10px; color: var(--text-muted); border: 1px solid transparent; border-radius: 7px; transition: all var(--duration-fast); }
.navigation__item:hover { color: var(--text-primary); background: var(--surface-hover); }
.navigation__item.is-active { color: var(--text-primary); background: linear-gradient(100deg, rgba(var(--accent-primary-rgb), .13), rgba(var(--accent-primary-rgb), .025)); border-color: rgba(var(--accent-primary-rgb), .18); }
.navigation__code { align-self: start; padding-top: 4px; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; }
.navigation__item.is-active .navigation__code { color: var(--accent-primary); }
.navigation__icon { font-size: 17px; }
.navigation__item.is-active .navigation__icon { color: var(--accent-primary); filter: drop-shadow(0 0 6px rgba(var(--accent-primary-rgb), .35)); }
.navigation__label { display: flex; flex-direction: column; padding-left: 6px; gap: 4px; }
.navigation__label strong { font-size: 12px; font-weight: 500; }
.navigation__label small { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .12em; }
.navigation__beam { position: absolute; right: -19px; width: 2px; height: 0; background: var(--accent-primary); box-shadow: 0 0 10px var(--accent-primary); transition: height var(--duration-normal); }
.navigation__item.is-active .navigation__beam { height: 30px; }
.sidebar__footer { margin-top: auto; padding: 18px 10px 0; border-top: 1px solid var(--border-subtle); }
.prototype-label { color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .12em; }
.prototype-meta { margin-top: 6px; color: var(--accent-primary); font-family: var(--font-mono); font-size: 8px; }
.workspace { min-width: 0; }
.topbar { position: sticky; top: 0; z-index: 15; display: flex; align-items: center; justify-content: space-between; height: 68px; padding: 0 28px; background: color-mix(in srgb, var(--bg-primary), transparent 14%); border-bottom: 1px solid var(--border-subtle); backdrop-filter: blur(20px); }
.topbar__path { display: flex; align-items: center; font-family: var(--font-mono); font-size: 10px; letter-spacing: .08em; gap: 10px; }
.topbar__path span { color: var(--accent-primary); }
.topbar__path i { color: var(--text-muted); font-style: normal; }
.topbar__path strong { color: var(--text-secondary); font-weight: 400; }
.topbar__right { display: flex; align-items: center; gap: 16px; }
.archive-os-link { display: flex; align-items: center; padding: 6px 9px; color: var(--accent-primary); border: 1px solid var(--border-strong); border-radius: 3px; font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; gap: 8px; }
.archive-os-link:hover { background: rgba(var(--accent-primary-rgb), .08); }
.read-only-badge { padding: 4px 7px; color: var(--success); background: rgba(var(--success-rgb), .06); border: 1px solid rgba(var(--success-rgb), .2); border-radius: 3px; font-family: var(--font-mono); font-size: 8px; letter-spacing: .1em; }
.theme-toggle { display: flex; align-items: center; padding: 6px 0; color: var(--text-muted); background: none; border: 0; cursor: pointer; font-family: var(--font-mono); font-size: 9px; gap: 6px; }
.theme-toggle:hover { color: var(--accent-primary); }
.user-chip { display: flex; align-items: center; color: var(--text-secondary); font-size: 11px; gap: 8px; }
.user-chip__avatar { display: grid; width: 26px; height: 26px; place-items: center; color: var(--accent-primary); background: rgba(var(--accent-primary-rgb), .08); border: 1px solid var(--border-strong); border-radius: 50%; font-family: var(--font-mono); }
.logout-button { color: var(--text-muted); background: none; border: 0; cursor: pointer; font-size: 11px; }
.logout-button:hover { color: var(--danger); }
.workspace__main { padding: 26px 28px 42px; }
@media (max-width: 1100px) {
  .app-shell { grid-template-columns: 82px minmax(0, 1fr); }
  .sidebar { padding-inline: 12px; }
  .brand { justify-content: center; padding: 0; }
  .brand__text, .system-badge span:not(.live-dot), .system-badge b, .navigation__caption, .navigation__code, .navigation__label, .sidebar__footer { display: none; }
  .system-badge { justify-content: center; margin-inline: 0; }
  .navigation__item { display: flex; justify-content: center; padding: 8px; }
  .navigation__beam { right: -13px; }
  .read-only-badge, .archive-os-link { display: none; }
}
@media (max-width: 760px) {
  .app-shell { grid-template-columns: 64px minmax(0, 1fr); }
  .workspace__main { padding: 20px 14px 32px; }
  .topbar { padding: 0 14px; }
  .topbar__right { gap: 9px; }
  .user-chip > span:last-child, .logout-button, .theme-toggle span { display: none; }
}
</style>
