import { onBeforeUnmount, onScopeDispose, ref } from 'vue'

export function usePolling(callback: () => void | Promise<void>, interval = 10_000) {
  const active = ref(false)
  let timer: ReturnType<typeof setInterval> | undefined

  function stop(): void {
    active.value = false
    if (timer) clearInterval(timer)
    timer = undefined
  }

  function tick(): void {
    if (document.visibilityState === 'visible') void callback()
  }

  function start(): void {
    stop()
    active.value = true
    timer = setInterval(tick, interval)
  }

  onScopeDispose(stop)
  onBeforeUnmount(stop)
  return { active, start, stop }
}
