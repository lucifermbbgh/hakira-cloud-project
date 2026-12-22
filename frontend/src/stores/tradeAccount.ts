import { computed, ref } from 'vue'
import { defineStore } from 'pinia'

import { getTradeAccounts } from '@/api/trade'
import type { TradeAccount } from '@/api/trade'

export const useTradeAccountStore = defineStore('tradeAccount', () => {
  const accounts = ref<TradeAccount[]>([])
  const selectedAccountId = ref('')
  const loading = ref(false)
  const selectedAccount = computed(() => accounts.value.find((account) => account.accountId === selectedAccountId.value))

  async function load(force = false): Promise<void> {
    if (loading.value || (accounts.value.length && !force)) return
    loading.value = true
    try {
      accounts.value = await getTradeAccounts()
      if (!accounts.value.some((account) => account.accountId === selectedAccountId.value)) {
        selectedAccountId.value = accounts.value[0]?.accountId ?? ''
      }
    } finally {
      loading.value = false
    }
  }

  function select(accountId: string): void {
    selectedAccountId.value = accountId
  }

  return { accounts, selectedAccountId, selectedAccount, loading, load, select }
})
