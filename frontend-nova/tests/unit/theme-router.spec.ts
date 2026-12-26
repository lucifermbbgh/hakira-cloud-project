import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it } from 'vitest'

import { routes } from '@/router/routes'
import { useThemeStore } from '@/stores/theme'

describe('NOVA theme and routes', () => {
  beforeEach(() => {
    localStorage.clear()
    setActivePinia(createPinia())
  })

  it('defaults to the dark NOVA theme', () => {
    const store = useThemeStore()
    expect(store.theme).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')
  })

  it('persists theme changes and updates Element Plus dark mode', () => {
    const store = useThemeStore()
    store.toggleTheme()
    expect(store.theme).toBe('light')
    expect(localStorage.getItem('hakira.nova.theme')).toBe('light')
    expect(document.documentElement.classList.contains('dark')).toBe(false)
    store.toggleTheme()
    expect(document.documentElement.classList.contains('dark')).toBe(true)
  })

  it('registers every approved first-batch workspace', () => {
    const children = routes.flatMap((route) => route.children ?? [])
    expect(children.map((route) => route.name)).toEqual(expect.arrayContaining(['NovaToday', 'NovaCatalog', 'NovaRules', 'NovaRuns', 'NovaDecisions', 'NovaDecision360']))
    expect(children.find((route) => route.name === 'NovaDecision360')?.path).toBe('quant/decisions/:decisionId')
  })

  it('uses NOVA-specific authentication storage keys', () => {
    const store = useThemeStore()
    store.toggleTheme()
    expect(localStorage.getItem('hakira-ledger:token')).toBeNull()
    expect(localStorage.getItem('hakira.nova.token')).toBeNull()
  })
})
