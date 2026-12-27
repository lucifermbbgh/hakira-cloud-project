import type { Page } from '@playwright/test'

import { expect } from './fixtures'

export async function login(page: Page, target = '/today'): Promise<void> {
  await page.goto(`/login?redirect=${encodeURIComponent(target)}`)
  await expect(page.getByTestId('login-submit')).toBeVisible()
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByTestId('login-submit').click()
  const expected = new URL(target, 'http://localhost:5174')
  await page.waitForURL((url) => {
    if (url.pathname !== expected.pathname) return false
    return [...expected.searchParams].every(([key, value]) => url.searchParams.get(key) === value)
  }, { timeout: 30_000 })
  await page.waitForLoadState('networkidle')
}
