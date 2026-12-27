import { mkdir } from 'node:fs/promises'
import path from 'node:path'

import { expect, test } from './fixtures'
import { login } from './support'

const outputDir = path.resolve('test-results/comparison')
const closedId = 'QD-20261223225038781576'

test('Archive OS 今日工作、人类决策索引、证据时间线和全量目录视觉证据', async ({ page }) => {
  await mkdir(outputDir, { recursive: true })
  await login(page, '/archive')
  await expect(page.getByTestId('archive-home')).toBeVisible()
  await expect(page.getByTestId('archive-card-title').first()).toBeVisible()
  await page.screenshot({ path: path.join(outputDir, 'archive-os-today-1440.png'), animations: 'disabled', fullPage: false })
  await page.getByTestId('open-archive-directory').click()
  await expect(page.locator('.directory-entry')).toHaveCount(34)
  await page.screenshot({ path: path.join(outputDir, 'archive-os-directory-1440.png'), animations: 'disabled' })
  await page.getByRole('button', { name: '关闭目录' }).click()
  await page.goto(`/archive/decisions?decisionId=${closedId}`)
  await expect(page.getByTestId('decision-evidence').locator('.evidence-timeline')).toBeVisible()
  await page.screenshot({ path: path.join(outputDir, 'archive-os-decisions-1440.png'), animations: 'disabled' })
  await page.setViewportSize({ width: 1280, height: 720 })
  const scroller = page.locator('.archive-module-page')
  await scroller.evaluate((element) => { element.scrollTop = 700 })
  await expect.poll(() => scroller.evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  await page.screenshot({ path: path.join(outputDir, 'archive-os-evidence-scroll-1280.png'), animations: 'disabled' })
})
