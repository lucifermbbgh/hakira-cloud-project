import { expect, test } from './fixtures'
import { login } from './support'

test('今日决策台展示真实高优风险、决策队列与 B0 数据健康', async ({ page }) => {
  await login(page)
  await expect(page.getByTestId('risk-list')).toBeVisible()
  await expect(page.getByTestId('risk-list').locator('.risk-item').first()).toBeVisible()
  await expect(page.getByTestId('decision-queue')).toContainText('QD-20261223224905901357')
  await expect(page.getByTestId('data-health')).toBeVisible()
  await expect(page.getByTestId('data-health')).toContainText('STREAM_INGEST_NORMALIZE')
  await expect(page.getByTestId('data-health')).toContainText('LIVE')
  await expect(page.locator('.metric-grid').first().locator('.metric-card').nth(3)).toContainText('RUNNING')
  await page.getByRole('tab', { name: /DLQ/ }).click()
  await expect(page.getByTestId('data-health')).toContainText('TEST')
  await page.getByTestId('today-refresh').click()
  await expect(page.getByTestId('risk-list')).toBeVisible()
})

test('1280×720 布局无横向溢出且空态不伪造内容', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 })
  await login(page)
  await expect(page.getByTestId('risk-list')).toBeVisible()
  const dimensions = await page.evaluate(() => ({ scroll: document.documentElement.scrollWidth, client: document.documentElement.clientWidth }))
  expect(dimensions.scroll).toBeLessThanOrEqual(dimensions.client + 1)
  await expect(page.locator('.command-hero')).toContainText('READ ONLY')
  await expect(page.locator('.command-hero')).not.toContainText('涨幅榜')
})
