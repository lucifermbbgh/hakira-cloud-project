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
  if (requiresAuth && !auth.isAuthenticated) return { name: 'NovaLogin', query: { redirect: to.fullPath } }
  if (to.name === 'NovaLogin' && auth.isAuthenticated) return { name: 'NovaToday' }
  return true
})

router.afterEach((to) => {
  document.title = `${String(to.meta.title ?? 'Workspace')} · NOVA`
})

window.addEventListener(AUTH_UNAUTHORIZED_EVENT, () => {
  const auth = useAuthStore()
  auth.logout()
  const current = router.currentRoute.value
  if (current.name !== 'NovaLogin') void router.push({ name: 'NovaLogin', query: { redirect: current.fullPath } })
})

export default router
