import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { login as loginRequest } from '@/api/auth'
import type { LoginCredentials } from '@/api/auth'
import { clearAuth, getStoredUsername, getToken, saveAuth } from '@/utils/authStorage'

export const useAuthStore = defineStore('auth', () => {
  const token = ref(getToken())
  const username = ref(getStoredUsername())
  const isAuthenticated = computed(() => Boolean(token.value))

  async function login(credentials: LoginCredentials): Promise<void> {
    const data = await loginRequest(credentials)
    if (!data.token) throw new Error('登录响应缺少 token')
    const displayName = data.username || credentials.username
    saveAuth(data.token, displayName)
    token.value = data.token
    username.value = displayName
  }

  function logout(): void {
    clearAuth()
    token.value = ''
    username.value = ''
  }

  return { token, username, isAuthenticated, login, logout }
})
