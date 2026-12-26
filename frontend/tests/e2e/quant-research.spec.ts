import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

import { openQuantMenu } from './navigation'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === path && response.request().method() !== 'OPTIONS'
  })
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  const body = await response.json()
  expect(body.resultCode ?? body.code).toBe(0)
  return response
}

test('量化行业指标、规则编辑器与运行结果只读验收', async ({ page }) => {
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
  await expect(page.getByRole('heading', { name: '量化研究工作台' })).toBeVisible()
  await expect(page.locator('.el-tree-node')).toHaveCount(7)
  await expect(page.locator('.quant-catalog-grid .el-table__body tbody tr')).toHaveCount(79)
  await expect(page.locator('.quant-catalog-bottom .el-card').first().locator('tbody tr')).toHaveCount(9)

  const values = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/values')
  await page.locator('.quant-catalog-grid .el-table__body tbody tr').first().click()
  expect((await values).status()).toBe(200)
  await expect(page.locator('.quant-catalog-bottom .el-card').last().locator('tbody tr')).toHaveCount(9)

  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '规则编辑器', exact: true }).click()
  await expect(page.locator('.quant-rule-layout > .el-card').first().locator('tbody tr')).toHaveCount(3)
  await page.getByRole('button', { name: '新建', exact: true }).click()
  await page.getByRole('button', { name: '添加指标' }).click()
  await expect(page.locator('.quant-rule-layout > .el-card').last().locator('.el-table__body tbody tr')).toHaveCount(1)
  await page.locator('.quant-rule-layout > .el-card').first().locator('tbody tr').filter({ hasText: 'QR-MED-SCORE-V1' }).click()

  const runDetail = page.waitForResponse((response) => /^\/quant\/runs\/[^/]+$/.test(new URL(response.url()).pathname))
  await page.getByRole('menuitem', { name: '运行结果看板', exact: true }).click()
  const runBody = await (await runDetail).json()
  expect(runBody.resultCode ?? runBody.code).toBe(0)
  await expect(page.getByText('股票池', { exact: true })).toBeVisible()
  await expect(page.locator('.metric-card').filter({ hasText: '股票池' })).toContainText('79')
  await expect(page.locator('.metric-card').filter({ hasText: '命中 / TopN' })).toContainText('10')
  await expect(page.locator('.metric-card').filter({ hasText: '平均分' })).toContainText(Number(runBody.data.run.avgScore).toFixed(2))
  await expect(page.locator('.quant-run-grid > .el-card').last().locator('.el-table__body > tbody > tr')).toHaveCount(79)
  await page.getByText('仅看命中 / TopN', { exact: true }).click()
  await expect(page.locator('.quant-run-grid > .el-card').last().locator('.el-table__body > tbody > tr')).toHaveCount(10)
  await page.locator('.quant-run-grid > .el-card').last().locator('.el-table__expand-icon').first().click()
  await expect(page.locator('.quant-result-detail tbody tr')).toHaveCount(5)
  await expect(page.getByText('益丰药房', { exact: true })).toBeVisible()
  await page.screenshot({ path: 'test-results/quant-research.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
