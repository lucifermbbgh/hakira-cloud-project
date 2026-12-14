import type { RouteRecordRaw } from 'vue-router'

export const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/LoginView.vue'),
    meta: { title: '登录' },
  },
  {
    path: '/',
    component: () => import('@/components/layout/AppLayout.vue'),
    redirect: { name: 'TradeDashboard' },
    meta: { requiresAuth: true },
    children: [
      {
        path: 'dashboard',
        name: 'TradeDashboard',
        component: () => import('@/views/dashboard/TradeDashboardView.vue'),
        meta: { title: '交易驾驶舱', menuPath: '/dashboard' },
      },
      {
        path: 'trade/positions',
        name: 'TradePositions',
        component: () => import('@/views/trade/PositionsView.vue'),
        meta: { title: '持仓与估值', menuPath: '/trade/positions' },
      },
      {
        path: 'trade/reconcile',
        name: 'TradeReconcile',
        component: () => import('@/views/trade/ReconcileView.vue'),
        meta: { title: '每日对账', menuPath: '/trade/reconcile' },
      },
      {
        path: 'trade/fills',
        name: 'TradeFills',
        component: () => import('@/views/trade/TradeFillsView.vue'),
        meta: { title: '成交记录', menuPath: '/trade/fills' },
      },
      {
        path: 'trade/orders',
        name: 'TradeOrders',
        component: () => import('@/views/trade/TradeOrdersView.vue'),
        meta: { title: '委托记录', menuPath: '/trade/orders' },
      },
      {
        path: 'audit',
        redirect: { name: 'AuditDashboard' },
      },
      {
        path: 'audit/dashboard',
        name: 'AuditDashboard',
        component: () => import('@/views/audit/AuditDashboardView.vue'),
        meta: { title: '审计看板', menuPath: '/audit/dashboard' },
      },
      {
        path: 'audit/findings',
        name: 'AuditFindings',
        component: () => import('@/views/audit/FindingListView.vue'),
        meta: { title: '异常命中', menuPath: '/audit/findings' },
      },
      {
        path: 'audit/rules',
        name: 'AuditRules',
        component: () => import('@/views/audit/RuleCatalogView.vue'),
        meta: { title: '审计规则目录', menuPath: '/audit/rules' },
      },
      {
        path: 'audit/runs',
        name: 'AuditRuns',
        component: () => import('@/views/audit/AuditRunsView.vue'),
        meta: { title: '审计跑批历史', menuPath: '/audit/runs' },
      },
      {
        path: 'audit/logs',
        name: 'AuditLogs',
        component: () => import('@/views/audit/AuditLogsView.vue'),
        meta: { title: '操作审计日志', menuPath: '/audit/logs' },
      },
      {
        path: 'audit/trace/:entryId',
        name: 'AuditTrace',
        component: () => import('@/views/audit/AuditTraceView.vue'),
        meta: { title: '凭证全链路追溯', menuPath: '/audit/findings' },
      },
      {
        path: 'accounting/vouchers',
        name: 'VoucherWorkbench',
        component: () => import('@/views/accounting/VoucherWorkbenchView.vue'),
        meta: { title: '凭证工作台', menuPath: '/accounting/vouchers' },
      },
      {
        path: 'accounting/vouchers/:entryId',
        name: 'VoucherDetail',
        component: () => import('@/views/accounting/VoucherDetailView.vue'),
        meta: { title: '凭证详情', menuPath: '/accounting/vouchers' },
      },
      {
        path: 'accounting/ledger',
        name: 'LedgerCenter',
        component: () => import('@/views/accounting/LedgerCenterView.vue'),
        meta: { title: '账簿中心', menuPath: '/accounting/ledger' },
      },
      {
        path: 'accounting/reports',
        name: 'ReportCenter',
        component: () => import('@/views/accounting/ReportCenterView.vue'),
        meta: { title: '报表中心', menuPath: '/accounting/reports' },
      },
      {
        path: 'accounting/report-delivery',
        name: 'ReportDelivery',
        component: () => import('@/views/accounting/ReportDeliveryView.vue'),
        meta: { title: '模板覆盖与导出记录', menuPath: '/accounting/report-delivery' },
      },
      {
        path: 'accounting/report-templates',
        redirect: { name: 'ReportDelivery' },
      },
      {
        path: 'accounting/budget',
        name: 'BudgetExecution',
        component: () => import('@/views/accounting/BudgetView.vue'),
        meta: { title: '预算执行', menuPath: '/accounting/budget' },
      },
      {
        path: 'accounting/reconciliation-runs',
        name: 'BatchReconciliation',
        component: () => import('@/views/accounting/BatchReconciliationView.vue'),
        meta: { title: '批处理对账', menuPath: '/accounting/reconciliation-runs' },
      },
      {
        path: 'system',
        redirect: { name: 'SystemUsers' },
      },
      {
        path: 'system/users',
        name: 'SystemUsers',
        component: () => import('@/views/system/UsersView.vue'),
        meta: { title: '用户与角色', menuPath: '/system/users' },
      },
      {
        path: 'system/roles',
        name: 'SystemRoles',
        component: () => import('@/views/system/RolesView.vue'),
        meta: { title: '角色与权限', menuPath: '/system/roles' },
      },
      {
        path: 'system/dictionaries',
        name: 'SystemDictionaries',
        component: () => import('@/views/system/DictionariesView.vue'),
        meta: { title: '基础字典', menuPath: '/system/dictionaries' },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/NotFoundView.vue'),
    meta: { title: '页面不存在' },
  },
]
