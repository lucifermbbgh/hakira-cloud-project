import Decimal from 'decimal.js'
import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}
function money(value: string | Decimal): string {
  return new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(value))
}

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
  const accountText = await page.locator('.filter-card .el-select').innerText()
  const accountId = accountText.match(/（([A-Z0-9-]+)）/)?.[1] ?? 'SIM-001'
  const positionBody = await readApi(page, `/trade/positions?accountId=${accountId}`)
  const rows = positionBody.data.map((item: any) => ({ ...item, value: item.marketValue ?? item.costAmount ?? 0 }))
  const positive = rows.filter((item: any) => new Decimal(item.value).gt(0))
  const zero = rows.filter((item: any) => !new Decimal(item.value).gt(0))
  const total = positive.reduce((sum: Decimal, item: any) => sum.plus(item.value), new Decimal(0))
  await expect(legend.locator('.position-legend__item')).toHaveCount(positive.length)
  for (const item of positive) {
    const percent = new Decimal(item.value).div(total).mul(100).toFixed(2)
    await expect(legend).toContainText(`${item.name || item.code} ${percent}% · ¥${money(item.value)}`)
  }
  for (const item of zero) await expect(legend).not.toContainText(item.name || item.code)
  await expect(page.locator('.position-chart-total')).toContainText('持仓总市值')
  await expect(page.locator('.position-chart-total')).toContainText(`¥${money(total)}`)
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
