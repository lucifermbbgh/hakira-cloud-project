import type { Component } from 'vue'

import RealtimeBigDataPage from './RealtimeBigDataPage.vue'
import SystemDictionariesPage from './SystemDictionariesPage.vue'
import SystemRolesPage from './SystemRolesPage.vue'
import SystemUsersPage from './SystemUsersPage.vue'
import './archive-operations.css'

const modules: Record<string, Component> = {
  'realtime-bigdata': RealtimeBigDataPage,
  'system-users': SystemUsersPage,
  'system-roles': SystemRolesPage,
  'system-dictionaries': SystemDictionariesPage,
}

export default modules
