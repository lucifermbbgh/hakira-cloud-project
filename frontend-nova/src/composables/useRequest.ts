import { ref } from 'vue'
import type { Ref } from 'vue'

import { getErrorMessage } from '@/api/result'

export function useRequest<Args extends unknown[], Data>(handler: (...args: Args) => Promise<Data>) {
  const data = ref<Data>() as Ref<Data | undefined>
  const error = ref('')
  const loading = ref(false)
  let sequence = 0

  async function execute(...args: Args): Promise<Data | undefined> {
    const current = ++sequence
    loading.value = true
    error.value = ''
    try {
      const result = await handler(...args)
      if (current === sequence) data.value = result
      return result
    } catch (cause) {
      if (current === sequence) error.value = getErrorMessage(cause)
      return undefined
    } finally {
      if (current === sequence) loading.value = false
    }
  }

  function reset(): void {
    sequence += 1
    data.value = undefined
    error.value = ''
    loading.value = false
  }

  return { data, error, loading, execute, reset }
}
