import { expect, test } from './fixtures'
import { login } from './support'

test('真实表单登录与退出', async ({ page }) => {
  await login(page)
  await expect(page.getByRole('heading', { name: '今日决策台' })).toBeVisible()
  await expect(page.locator('.user-chip')).toContainText('admin')
  await page.getByRole('button', { name: '退出' }).click()
  await expect(page).toHaveURL(/\/login$/)
})

test('未登录访问保留原始目标', async ({ page }) => {
  await page.goto('/quant/research/rules?ruleId=QR-MED-SCORE-V1')
  await expect(page).toHaveURL(/\/login\?redirect=/)
  await expect(page.getByTestId('login-submit')).toBeVisible()
})

test('真实 401 清理 NOVA 凭据并回登录', async ({ page }) => {
  await page.addInitScript(() => localStorage.setItem('hakira.nova.token', 'invalid-nova-token'))
  await page.goto('/today')
  await expect(page).toHaveURL(/\/login\?redirect=/, { timeout: 30_000 })
  await expect(page.getByTestId('login-submit')).toBeVisible()
  const token = await page.evaluate(() => localStorage.getItem('hakira.nova.token'))
  expect(token).toBeNull()
})

test('Dark Light 主题切换、持久化与 Reduced Motion', async ({ page }) => {
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await login(page)
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
  await page.getByTestId('theme-toggle').click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  expect(await page.evaluate(() => localStorage.getItem('hakira.nova.theme'))).toBe('light')
  await page.reload()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  const duration = await page.locator('.nova-enter').first().evaluate((element) => getComputedStyle(element).animationDuration)
  expect(['1e-05s', '0.00001s', '0s']).toContain(duration)
})
