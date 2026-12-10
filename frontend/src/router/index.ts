import { createRouter, createWebHistory } from 'vue-router'

import { AUTH_UNAUTHORIZED_EVENT } from '@/api/http'
import { routes } from '@/router/routes'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach((to) => {
  const auth = useAuthStore()
  const requiresAuth = to.matched.some((record) => record.meta.requiresAuth)
  if (requiresAuth && !auth.isAuthenticated) {
    return { name: 'Login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'Login' && auth.isAuthenticated) {
    return { name: 'TradeDashboard' }
  }
  return true
})

router.afterEach((to) => {
  document.title = to.meta.title
    ? `${String(to.meta.title)} · 财务账簿系统`
    : '财务账簿会计审计一体化系统'
})

window.addEventListener(AUTH_UNAUTHORIZED_EVENT, () => {
  const auth = useAuthStore()
  auth.logout()
  const current = router.currentRoute.value
  if (current.name !== 'Login') {
    void router.push({ name: 'Login', query: { redirect: current.fullPath } })
  }
})

export default router
