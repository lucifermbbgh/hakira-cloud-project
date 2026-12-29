import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

import { openQuantMenu } from './navigation'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}
async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => new URL(response.url()).origin === 'http://localhost:9000' && new URL(response.url()).pathname === path && response.request().method() !== 'OPTIONS')
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  return response
}

test('标的与行业及运行结果使用真实接口，不依赖固定样张数量', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })
  await page.goto('/quant/research')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await waitForApi(page, '/quant/rules', () => page.goto('/quant/research'))
  await expect(page.getByTestId('quant-industry-page')).toBeVisible()
  const industries = (await readApi(page, '/quant/industries')).data
  const members = (await readApi(page, '/quant/industry/members?industryCode=SW21-MED')).data
  await expect(page.locator('.el-tree-node')).toHaveCount(industries.length)
  await expect(page.locator('.quant-catalog-grid .el-table__body tbody tr')).toHaveCount(members.length)
  await expect(page.getByText('不代表实时行业成分', { exact: false })).toBeVisible()

  const valuesResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/values')
  await page.locator('.quant-catalog-grid .el-table__body tbody tr').first().click()
  const values = await (await valuesResponse).json()
  expect(values.resultCode ?? values.code).toBe(0)
  await expect(page.locator('.reconcile-panel .el-table__body tbody tr')).toHaveCount(values.data.length)

  const runResponse = page.waitForResponse((response) => /^\/quant\/runs\/[^/]+$/.test(new URL(response.url()).pathname))
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '运行结果看板', exact: true }).click()
  const runBody = await (await runResponse).json()
  expect(runBody.resultCode ?? runBody.code).toBe(0)
  await expect(page.getByText('股票池', { exact: true })).toBeVisible()
  await expect(page.locator('.metric-card').filter({ hasText: '股票池' })).toContainText(String(runBody.data.run.universeSize))
  await expect(page.locator('.metric-card').filter({ hasText: '命中 / TopN' })).toContainText(String(runBody.data.run.hitCount))
  await expect(page.locator('.metric-card').filter({ hasText: '平均分' })).toContainText(Number(runBody.data.run.avgScore).toFixed(2))
  await expect(page.locator('.quant-run-grid > .el-card').last().locator('.el-table__body > tbody > tr')).toHaveCount(runBody.data.results.length)
  await page.getByText('仅看命中 / TopN', { exact: true }).click()
  await expect(page.locator('.quant-run-grid > .el-card').last().locator('.el-table__body > tbody > tr')).toHaveCount(runBody.data.results.filter((item: any) => item.triggered).length)
  await page.locator('.quant-run-grid > .el-card').last().locator('.el-table__expand-icon').first().click()
  await expect(page.locator('.quant-result-detail tbody tr')).toHaveCount(runBody.data.results[0].detail.items.length)
  await expect(page.getByText(runBody.data.results[0].name, { exact: true }).first()).toBeVisible()
  await page.screenshot({ path: 'test-results/quant-research.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
