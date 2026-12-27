import type { Component } from 'vue'

import AuditChainModule from './AuditChainModule.vue'
import AuditDashboardModule from './AuditDashboardModule.vue'
import AuditFindingsModule from './AuditFindingsModule.vue'
import AuditLogsModule from './AuditLogsModule.vue'
import AuditRulesModule from './AuditRulesModule.vue'
import AuditRunsModule from './AuditRunsModule.vue'
import AuditTraceModule from './AuditTraceModule.vue'

const modules: Record<string, Component> = {
  'audit-dashboard': AuditDashboardModule,
  'audit-findings': AuditFindingsModule,
  'audit-rules': AuditRulesModule,
  'audit-runs': AuditRunsModule,
  'audit-logs': AuditLogsModule,
  'audit-trace': AuditTraceModule,
  'audit-chain': AuditChainModule,
}

export default modules
