import { mkdir } from 'node:fs/promises'
import path from 'node:path'

import { expect, test } from './fixtures'
import { login } from './support'

const outputDir = path.resolve('test-results/comparison')
const pages = [
  ['trade-orders', 'trade-orders'],
  ['accounting-vouchers', 'accounting-vouchers'],
  ['audit-findings', 'audit-findings'],
  ['quant-runs', 'quant-runs'],
  ['realtime-bigdata', 'realtime-bigdata'],
  ['system-roles', 'system-roles'],
] as const

test('全量 Archive OS 首页、决策与六域视觉证据', async ({ page }) => {
  test.setTimeout(180_000)
  await mkdir(outputDir, { recursive: true })
  await login(page, '/archive')
  await page.waitForLoadState('networkidle')
  await page.screenshot({ path: path.join(outputDir, 'full-archive-home-1440.png'), animations: 'disabled' })
  await page.getByTestId('open-archive-directory').click()
  await expect(page.getByTestId('archive-directory')).toBeVisible()
  await page.screenshot({ path: path.join(outputDir, 'full-archive-directory-1440.png'), animations: 'disabled' })
  await page.getByRole('button', { name: '关闭目录' }).click()
  await page.goto('/archive/decisions')
  await page.waitForLoadState('networkidle')
  await page.screenshot({ path: path.join(outputDir, 'full-archive-decisions-1440.png'), animations: 'disabled' })
  for (const [moduleId, name] of pages) {
    await page.goto(`/archive/module/${moduleId}`)
    await expect(page.locator(`[data-testid="archive-domain-module"][data-module-id="${moduleId}"]`)).toBeVisible({ timeout: 30_000 })
    await page.waitForLoadState('networkidle')
    await page.screenshot({ path: path.join(outputDir, `full-archive-${name}-1440.png`), animations: 'disabled' })
  }
  await page.goto('/archive')
  await page.setViewportSize({ width: 1280, height: 720 })
  await page.waitForLoadState('networkidle')
  await page.screenshot({ path: path.join(outputDir, 'full-archive-home-1280.png'), animations: 'disabled' })
})
