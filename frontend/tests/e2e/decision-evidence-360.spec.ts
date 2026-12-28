import { expect, test } from '@playwright/test'

import { openQuantMenu } from './navigation'

test('决策页显示 Decision 360 证据链与阻塞下一步', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  await page.goto('/quant/research')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page.getByRole('heading', { name: '量化研究工作台' })).toBeVisible()
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '决策与复盘', exact: true }).click()

  const panel = page.locator('[data-testid="decision-evidence-360"]')
  await expect(panel).toBeVisible()
  await expect(panel).toContainText('决策证据 360')
  await expect(panel).toContainText('非正式 / 仅研究')
  await expect(panel).toContainText('显式执行关联')
  await expect(panel).toContainText('未关联')
  await expect(panel).toContainText('决策尚未确认')
  await expect(panel).toContainText('先确认决策')
  expect(errors).toEqual([])
  await page.screenshot({ path: 'test-results/decision-evidence-360.png', fullPage: true })
})
