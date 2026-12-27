import type { Component } from 'vue'

import AccountWorkspace from '@/archive/domains/trade/components/AccountWorkspace.vue'
import MarketModule from '@/archive/domains/trade/components/MarketModule.vue'
import OperationsModule from '@/archive/domains/trade/components/OperationsModule.vue'
import PortfoliosModule from '@/archive/domains/trade/components/PortfoliosModule.vue'
import RecordsWorkspace from '@/archive/domains/trade/components/RecordsWorkspace.vue'
import StrategiesModule from '@/archive/domains/trade/components/StrategiesModule.vue'
import StrategyDetailModule from '@/archive/domains/trade/components/StrategyDetailModule.vue'

const tradeArchiveModules: Record<string, Component> = {
  'trade-dashboard': AccountWorkspace,
  'trade-positions': AccountWorkspace,
  'trade-reconcile': AccountWorkspace,
  'trade-fills': RecordsWorkspace,
  'trade-orders': RecordsWorkspace,
  'trade-market': MarketModule,
  'trade-strategies': StrategiesModule,
  'trade-strategy-detail': StrategyDetailModule,
  'trade-portfolios': PortfoliosModule,
  'trade-operations': OperationsModule,
}

export default tradeArchiveModules
