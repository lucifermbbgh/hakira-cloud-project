import { mkdir } from 'node:fs/promises'
import path from 'node:path'

import { expect, test } from './fixtures'
import { login } from './support'

const outputDir = path.resolve('test-results/comparison')
const closedId = 'QD-20261223225038781576'

test('Archive OS 档案阵列、目录和阅读器视觉证据', async ({ page }) => {
  await mkdir(outputDir, { recursive: true })
  await login(page, `/archive?decisionId=${closedId}`)
  await expect(page.getByTestId('archive-selected-id')).toHaveText(closedId)
  await expect(page.getByTestId('access-archive-file')).toBeEnabled()
  await expect(page.locator('.rack-column').nth(3)).toContainText('13')
  await expect(page.locator('.rack-column').nth(4)).toContainText('12')
  await page.screenshot({ path: path.join(outputDir, 'archive-os-rack-1440.png'), animations: 'disabled' })
  await page.getByTestId('access-archive-file').click()
  await expect(page.getByTestId('archive-dossier')).toBeVisible()
  await page.screenshot({ path: path.join(outputDir, 'archive-os-dossier-1440.png'), animations: 'disabled' })
  await page.getByTestId('close-archive-dossier').click()
  await page.getByTestId('open-archive-directory').click()
  await expect(page.locator('.directory-entry')).toHaveCount(34)
  await page.screenshot({ path: path.join(outputDir, 'archive-os-directory-1440.png'), animations: 'disabled' })
  await page.getByRole('button', { name: '关闭目录' }).click()
  await page.setViewportSize({ width: 1280, height: 720 })
  await page.screenshot({ path: path.join(outputDir, 'archive-os-rack-1280.png'), animations: 'disabled' })
  await page.getByTestId('access-archive-file').click()
  await page.locator('.dossier-fields').hover()
  await page.mouse.wheel(0, 600)
  await expect.poll(() => page.locator('.dossier').evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  await page.screenshot({ path: path.join(outputDir, 'archive-os-dossier-scroll-1280.png'), animations: 'disabled' })
})
