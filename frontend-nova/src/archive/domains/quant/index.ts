import type { Component } from 'vue'

import QuantCatalog from './QuantCatalog.vue'
import QuantDecisions from './QuantDecisions.vue'
import QuantRules from './QuantRules.vue'
import QuantRuns from './QuantRuns.vue'
import './archive-quant.css'

const modules: Record<string, Component> = {
  'quant-catalog': QuantCatalog,
  'quant-rules': QuantRules,
  'quant-runs': QuantRuns,
  'quant-decisions': QuantDecisions,
}

export default modules
