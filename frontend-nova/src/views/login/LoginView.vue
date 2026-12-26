<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getErrorMessage } from '@/api/result'
import { useAuthStore } from '@/stores/auth'
import { useThemeStore } from '@/stores/theme'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const themeStore = useThemeStore()
const form = reactive({ username: 'admin', password: 'admin123' })
const loading = ref(false)
const error = ref('')
async function submit(): Promise<void> {
  if (!form.username || !form.password) { error.value = '请输入用户名和密码'; return }
  loading.value = true
  error.value = ''
  try {
    await auth.login(form)
    const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/') && !route.query.redirect.startsWith('//') ? route.query.redirect : '/today'
    await router.push(redirect)
  } catch (cause) {
    error.value = getErrorMessage(cause)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <main class="login-screen">
    <button class="login-theme" data-testid="login-theme-toggle" @click="themeStore.toggleTheme">{{ themeStore.theme === 'dark' ? 'LIGHT MODE' : 'DARK MODE' }}</button>
    <section class="login-hero">
      <div class="login-brand"><span>N</span><strong>NOVA</strong></div>
      <div class="hero-orbit" aria-hidden="true"><i /><i /><i /><b>360</b></div>
      <div class="hero-copy">
        <div class="kicker">NEXT-GENERATION FINANCIAL WORKSPACE</div>
        <h1>让每一条决策<br /><span>都有迹可循。</span></h1>
        <p>连接研究、风险、执行与复盘。以真实业务证据驱动判断，以更清晰的空间层次理解复杂关系。</p>
      </div>
      <div class="hero-status"><span><i class="live-dot" /> REAL DATA CONNECTED</span><span>DECISION / EXECUTION / REVIEW</span></div>
    </section>
    <section class="login-access">
      <div class="access-panel nova-enter">
        <div class="access-panel__head"><span class="kicker">SECURE ACCESS / 01</span><span class="status-tag status-tag--success">GATEWAY 9000</span></div>
        <h2>进入 NOVA</h2>
        <p>使用现有账簿系统身份认证</p>
        <form @submit.prevent="submit">
          <label><span>USER ID / 用户名</span><el-input v-model="form.username" size="large" autocomplete="username" data-testid="login-username" /></label>
          <label><span>ACCESS KEY / 密码</span><el-input v-model="form.password" size="large" type="password" show-password autocomplete="current-password" data-testid="login-password" /></label>
          <div v-if="error" class="login-error" role="alert">{{ error }}</div>
          <el-button native-type="submit" type="primary" size="large" :loading="loading" data-testid="login-submit">连接工作台 <span>→</span></el-button>
        </form>
        <div class="access-panel__foot"><span>AUTHENTICATION VIA /login</span><span>READ ONLY PROTOTYPE</span></div>
      </div>
    </section>
  </main>
</template>

<style scoped>
.login-screen { position: relative; display: grid; grid-template-columns: minmax(0, 1.35fr) minmax(420px, .65fr); min-height: 100vh; overflow: hidden; }
.login-screen::before { position: absolute; inset: 0; content: ""; pointer-events: none; background: linear-gradient(115deg, transparent 55%, rgba(var(--accent-primary-rgb), .035)); }
.login-theme { position: absolute; top: 24px; right: 28px; z-index: 5; padding: 8px 10px; color: var(--text-muted); background: transparent; border: 1px solid var(--border-subtle); border-radius: 4px; cursor: pointer; font-family: var(--font-mono); font-size: 9px; }
.login-hero { position: relative; display: flex; flex-direction: column; justify-content: center; min-height: 100vh; padding: 70px clamp(48px, 7vw, 116px); border-right: 1px solid var(--border-subtle); }
.login-brand { position: absolute; top: 34px; left: clamp(48px, 7vw, 116px); display: flex; align-items: center; gap: 12px; }
.login-brand > span { display: grid; width: 32px; height: 32px; place-items: center; color: var(--accent-ink); background: var(--accent-primary); font-family: var(--font-mono); font-weight: 800; clip-path: polygon(20% 0,100% 0,100% 80%,80% 100%,0 100%,0 20%); }
.login-brand strong { font-size: 17px; letter-spacing: .22em; }
.hero-copy { position: relative; z-index: 2; max-width: 680px; }
h1 { margin: 20px 0 24px; font-size: clamp(42px, 5.2vw, 76px); font-weight: 300; line-height: 1.18; letter-spacing: -.055em; }
h1 span { color: var(--accent-primary); text-shadow: 0 0 36px rgba(var(--accent-primary-rgb), .16); }
.hero-copy p { max-width: 530px; margin: 0; color: var(--text-secondary); font-size: 14px; line-height: 2; }
.hero-orbit { position: absolute; top: 50%; right: -8%; width: min(44vw, 600px); aspect-ratio: 1; transform: translateY(-50%); opacity: .6; }
.hero-orbit i { position: absolute; inset: 10%; border: 1px solid var(--border-strong); border-radius: 50%; }
.hero-orbit i:nth-child(2) { inset: 25%; border-style: dashed; transform: rotate(35deg); }
.hero-orbit i:nth-child(3) { inset: 40%; background: radial-gradient(circle, rgba(var(--accent-primary-rgb), .1), transparent 65%); border-color: rgba(var(--accent-primary-rgb), .32); box-shadow: 0 0 80px rgba(var(--accent-primary-rgb), .08); }
.hero-orbit b { position: absolute; top: 48%; left: 48%; color: rgba(var(--accent-primary-rgb), .16); font-family: var(--font-mono); font-size: 68px; font-weight: 300; }
.hero-status { position: absolute; right: 48px; bottom: 30px; left: clamp(48px, 7vw, 116px); display: flex; justify-content: space-between; color: var(--text-muted); font-family: var(--font-mono); font-size: 8px; letter-spacing: .08em; }
.hero-status span { display: flex; align-items: center; gap: 8px; }
.login-access { display: grid; place-items: center; min-height: 100vh; padding: 64px clamp(28px, 4vw, 66px); background: color-mix(in srgb, var(--bg-secondary), transparent 20%); }
.access-panel { width: 100%; max-width: 430px; padding: 32px; background: var(--surface-panel); border: 1px solid var(--border-strong); border-radius: var(--radius-lg); box-shadow: var(--shadow-panel), 0 0 70px rgba(var(--accent-primary-rgb), .05); backdrop-filter: blur(24px); }
.access-panel__head { display: flex; align-items: center; justify-content: space-between; }
h2 { margin: 34px 0 8px; font-size: 28px; font-weight: 500; letter-spacing: -.04em; }
.access-panel > p { margin: 0 0 30px; color: var(--text-muted); font-size: 12px; }
form { display: flex; flex-direction: column; gap: 22px; }
label { display: flex; flex-direction: column; gap: 9px; }
label > span { color: var(--text-muted); font-family: var(--font-mono); font-size: 9px; letter-spacing: .1em; }
form .el-button { width: 100%; height: 48px; margin-top: 4px; letter-spacing: .06em; }
form .el-button span { margin-left: 12px; }
.login-error { padding: 10px 12px; color: var(--danger); background: rgba(var(--danger-rgb), .06); border-left: 2px solid var(--danger); font-size: 12px; }
.access-panel__foot { display: flex; justify-content: space-between; margin-top: 28px; padding-top: 18px; color: var(--text-muted); border-top: 1px solid var(--border-subtle); font-family: var(--font-mono); font-size: 7px; letter-spacing: .06em; }
@media (max-width: 900px) {
  .login-screen { grid-template-columns: 1fr; }
  .login-hero { min-height: 44vh; padding: 100px 32px 56px; border-right: 0; }
  .login-brand { left: 32px; }
  .hero-copy h1 { font-size: 42px; }
  .hero-orbit, .hero-status { display: none; }
  .login-access { min-height: 56vh; padding: 32px 20px; }
}
</style>
