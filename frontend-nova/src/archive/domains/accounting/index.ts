import type { Component } from 'vue'

import BudgetPage from './BudgetPage.vue'
import DeliveryPage from './DeliveryPage.vue'
import LedgerPage from './LedgerPage.vue'
import ReconciliationPage from './ReconciliationPage.vue'
import ReportsPage from './ReportsPage.vue'
import VoucherDetailPage from './VoucherDetailPage.vue'
import VouchersPage from './VouchersPage.vue'

const modules: Record<string, Component> = {
  'accounting-vouchers': VouchersPage,
  'accounting-voucher-detail': VoucherDetailPage,
  'accounting-ledger': LedgerPage,
  'accounting-reports': ReportsPage,
  'accounting-delivery': DeliveryPage,
  'accounting-budget': BudgetPage,
  'accounting-reconciliation': ReconciliationPage,
}

export default modules
