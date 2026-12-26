import { ref } from 'vue'
import { defineStore } from 'pinia'

export type NovaTheme = 'dark' | 'light'

const storageKey = 'hakira.nova.theme'

function initialTheme(): NovaTheme {
  return localStorage.getItem(storageKey) === 'light' ? 'light' : 'dark'
}

function applyTheme(theme: NovaTheme): void {
  document.documentElement.dataset.theme = theme
  document.documentElement.classList.toggle('dark', theme === 'dark')
  document.querySelector('meta[name="theme-color"]')?.setAttribute('content', theme === 'dark' ? '#07111f' : '#f3f7fa')
}

export const useThemeStore = defineStore('theme', () => {
  const theme = ref<NovaTheme>(initialTheme())
  applyTheme(theme.value)

  function toggleTheme(): void {
    theme.value = theme.value === 'dark' ? 'light' : 'dark'
    localStorage.setItem(storageKey, theme.value)
    applyTheme(theme.value)
  }

  return { theme, toggleTheme }
})
