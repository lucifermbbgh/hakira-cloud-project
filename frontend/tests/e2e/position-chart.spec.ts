import { expect, test } from '@playwright/test'

test('持仓饼图过滤零市值并展示总市值、占比和行情日期', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  await page.goto('/login')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/\/dashboard/)

  const chart = page.locator('.position-distribution-chart')
  const legend = page.locator('.position-legend')
  await expect(chart).toBeVisible()
  await expect(legend).toBeVisible()
  await expect(legend.locator('.position-legend__item')).toHaveCount(8)
  await expect(legend).toContainText('沪深300ETF华泰柏瑞 29.12% · ¥52,780.00')
  await expect(legend).toContainText('浦发银行 3.50% · ¥6,348.00')
  await expect(legend).not.toContainText('创业板50ETF华安')
  await expect(legend).not.toContainText('科创50ETF华夏')
  await expect(page.locator('.position-chart-total')).toContainText('持仓总市值')
  await expect(page.locator('.position-chart-total')).toContainText('¥181,260.70')
  await expect(page.locator('.position-distribution-card .panel-title')).toContainText(/数据截至 \d{4}-\d{2}-\d{2}/)

  const chartBox = await chart.boundingBox()
  const legendBox = await legend.boundingBox()
  expect(chartBox).not.toBeNull()
  expect(legendBox).not.toBeNull()
  if (chartBox && legendBox) expect(legendBox.y).toBeGreaterThanOrEqual(chartBox.y + chartBox.height)
  await page.locator('.position-distribution-card').screenshot({ path: 'test-results/position-distribution.png' })

  await page.setViewportSize({ width: 500, height: 900 })
  await expect(page.locator('.position-distribution-card')).toBeVisible()
  const columns = await legend.evaluate((element) => getComputedStyle(element).gridTemplateColumns)
  expect(columns.split(' ')).toHaveLength(1)
  expect(errors).toEqual([])
})
