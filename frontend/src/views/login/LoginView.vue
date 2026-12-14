<script setup lang="ts">
import { Lock, User } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'

import { getErrorMessage } from '@/api/result'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const formRef = ref<FormInstance>()
const loading = ref(false)
const error = ref('')
const form = reactive({
  username: import.meta.env.DEV ? 'admin' : '',
  password: import.meta.env.DEV ? 'admin123' : '',
})
const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

async function submit(): Promise<void> {
  if (!formRef.value || loading.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  error.value = ''
  try {
    await auth.login({ username: form.username.trim(), password: form.password })
    ElMessage.success('登录成功')
    const redirect = route.query.redirect
    const target =
      typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//')
        ? redirect
        : '/dashboard'
    await router.replace(target)
  } catch (reason) {
    error.value = getErrorMessage(reason)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <main class="login-page">
    <section class="login-intro">
      <div class="login-intro__brand"><span>H</span> Hakira Ledger</div>
      <div class="login-intro__content">
        <p class="eyebrow">FINANCE · ACCOUNTING · AUDIT</p>
        <h1>让每一笔账务<br />清晰、平衡、可追溯</h1>
        <p>连接交易、凭证、账簿与审计规则，为财务团队提供统一可靠的工作入口。</p>
        <div class="login-feature-list">
          <span>交易与账簿每日核对</span>
          <span>凭证全链路状态管理</span>
          <span>三大报表统一呈现</span>
        </div>
      </div>
      <small>财务账簿会计审计一体化系统</small>
    </section>
    <section class="login-panel">
      <div class="login-card">
        <p class="eyebrow">WELCOME BACK</p>
        <h2>欢迎登录</h2>
        <p class="login-card__subtitle">使用系统账户进入你的工作台</p>
        <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" />
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          size="large"
          @keyup.enter="submit"
        >
          <el-form-item label="用户名" prop="username">
            <el-input v-model="form.username" :prefix-icon="User" autocomplete="username" placeholder="请输入用户名" />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input v-model="form.password" :prefix-icon="Lock" type="password" show-password autocomplete="current-password" placeholder="请输入密码" />
          </el-form-item>
          <el-button type="primary" class="login-submit" :loading="loading" @click="submit">
            {{ loading ? '正在登录…' : '登 录' }}
          </el-button>
        </el-form>
        <p class="login-hint">开发环境账号：admin / admin123</p>
      </div>
    </section>
  </main>
</template>
