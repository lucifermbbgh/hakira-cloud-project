import type { RouteRecordRaw } from 'vue-router'

export const routes: RouteRecordRaw[] = [
  {
    path: '/login', name: 'NovaLogin', component: () => import('@/views/login/LoginView.vue'), meta: { title: '接入认证' },
  },
  {
    path: '/archive', component: () => import('@/components/archive/ArchiveShell.vue'), meta: { requiresAuth: true },
    children: [
      { path: '', name: 'NovaArchiveHome', component: () => import('@/views/archive/ArchiveHomeView.vue'), meta: { title: '今日工作 · Archive OS' } },
      { path: 'decisions', name: 'NovaArchiveDecisions', component: () => import('@/views/archive/ArchiveDecisionsView.vue'), meta: { title: '决策档案 · Archive OS' } },
      { path: 'module/:moduleId', name: 'NovaArchiveModule', component: () => import('@/views/archive/ArchiveModuleView.vue'), meta: { title: '业务档案 · Archive OS' } },
    ],
  },
  {
    path: '/', component: () => import('@/components/layout/AppShell.vue'), redirect: { name: 'NovaToday' }, meta: { requiresAuth: true },
    children: [
      { path: 'today', name: 'NovaToday', component: () => import('@/views/today/TodayDecisionView.vue'), meta: { title: '今日决策台' } },
      { path: 'quant/research', redirect: { name: 'NovaCatalog' } },
      { path: 'quant/research/catalog', name: 'NovaCatalog', component: () => import('@/views/research/CatalogView.vue'), meta: { title: '行业与指标' } },
      { path: 'quant/research/rules', name: 'NovaRules', component: () => import('@/views/research/RulesView.vue'), meta: { title: '规则与参数' } },
      { path: 'quant/research/runs', name: 'NovaRuns', component: () => import('@/views/research/RunsView.vue'), meta: { title: '运行结果' } },
      { path: 'quant/research/decisions', name: 'NovaDecisions', component: () => import('@/views/research/DecisionsView.vue'), meta: { title: '决策与复盘' } },
      { path: 'quant/decisions/:decisionId', name: 'NovaDecision360', component: () => import('@/views/decision/Decision360View.vue'), meta: { title: 'Decision 360' } },
    ],
  },
  { path: '/:pathMatch(.*)*', name: 'NovaNotFound', component: () => import('@/views/error/NotFoundView.vue'), meta: { title: '坐标不存在' } },
]
