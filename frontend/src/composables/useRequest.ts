import { ref } from 'vue'
import type { Ref } from 'vue'

import { getErrorMessage } from '@/api/result'

export function useRequest<T, Args extends unknown[] = []>(
  handler: (...args: Args) => Promise<T>,
): {
  data: Ref<T | undefined>
  loading: Ref<boolean>
  error: Ref<string>
  execute: (...args: Args) => Promise<T | undefined>
  reset: () => void
} {
  const data = ref<T>() as Ref<T | undefined>
  const loading = ref(false)
  const error = ref('')
  let sequence = 0

  async function execute(...args: Args): Promise<T | undefined> {
    const current = ++sequence
    loading.value = true
    error.value = ''
    try {
      const result = await handler(...args)
      if (current === sequence) data.value = result
      return result
    } catch (reason) {
      if (current === sequence) error.value = getErrorMessage(reason)
      return undefined
    } finally {
      if (current === sequence) loading.value = false
    }
  }

  function reset(): void {
    sequence += 1
    data.value = undefined
    loading.value = false
    error.value = ''
  }

  return { data, loading, error, execute, reset }
}
