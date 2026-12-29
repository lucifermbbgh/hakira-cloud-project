import { createPinia, setActivePinia } from 'pinia'
import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import { AUTH_UNAUTHORIZED_EVENT } from '@/api/http'
import router from '@/router'
import { useAuthStore } from '@/stores/auth'
import { clearAuth, saveAuth } from '@/utils/authStorage'

describe('认证路由', () => {
  beforeEach(() => {
    const values = new Map<string, string>()
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => values.get(key) ?? null,
      setItem: (key: string, value: string) => values.set(key, value),
      removeItem: (key: string) => values.delete(key),
    })
    window.scrollTo = vi.fn()
    clearAuth()
    setActivePinia(createPinia())
  })

  it('未登录跳登录，登录后访问受保护路由，401 自动退出', async () => {
    await router.replace('/login')
    await router.push('/trade/positions')
    expect(router.currentRoute.value.name).toBe('Login')
    expect(router.currentRoute.value.query.redirect).toBe('/trade/positions')

    saveAuth('test-token', 'admin')
    const auth = useAuthStore()
    auth.token = 'test-token'
    auth.username = 'admin'
    await router.push('/trade/positions')
    expect(router.currentRoute.value.name).toBe('TradePositions')

    await router.push('/audit/dashboard')
    expect(router.currentRoute.value.name).toBe('AuditDashboard')

    await router.push('/accounting/report-delivery')
    expect(router.currentRoute.value.name).toBe('ReportDelivery')

    await router.push('/accounting/reconciliation-runs')
    expect(router.currentRoute.value.name).toBe('BatchReconciliation')

    await router.push('/system/roles')
    expect(router.currentRoute.value.name).toBe('SystemRoles')

    await router.push('/realtime/bigdata')
    expect(router.currentRoute.value.name).toBe('BigDataOperations')

    await router.push('/quant/research/rules')
    expect(router.currentRoute.value.name).toBe('QuantRules')
    await router.push('/quant/research/hits')
    expect(router.currentRoute.value.name).toBe('QuantRuleHits')
    await router.push('/quant/research/metrics/ROC20')
    expect(router.currentRoute.value.name).toBe('QuantMetricDetail')
    await router.push('/quant/research/rules/QR-MED-TRIGGER-V1')
    expect(router.currentRoute.value.name).toBe('QuantRuleDetail')
    await router.push('/quant/research')
    expect(router.currentRoute.value.name).toBe('QuantCatalog')

    window.dispatchEvent(new CustomEvent(AUTH_UNAUTHORIZED_EVENT))
    await flushPromises()
    expect(auth.isAuthenticated).toBe(false)
    expect(router.currentRoute.value.name).toBe('Login')
  })
})
