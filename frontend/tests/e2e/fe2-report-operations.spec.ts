import { readFile } from 'node:fs/promises'

import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => response.url().startsWith('http://localhost:9000' + path) && response.request().method() !== 'OPTIONS')
  await action()
  const response = await pending
  const raw = await response.text()
  const body = JSON.parse(raw)
  expect(response.status(), raw).toBe(200)
  expect(body.resultCode ?? body.code, raw).toBe(0)
  return response
}

test('FE-2 报表交付、预算与批处理对账只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|8085|8086)/.test(request.url())) downstream.push(request.url())
    const readOnlyPost = request.url().endsWith('/entry/search')
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login') && !readOnlyPost) writes.push(request.url())
  })
  await page.goto('/accounting/reports')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await expect(page.getByRole('heading', { name: '报表中心' })).toBeVisible()

  for (const format of ['csv', 'xlsx'] as const) {
    const downloadPending = page.waitForEvent('download')
    const path = format === 'csv' ? '/report/export/balance-sheet' : '/report/render/balance-sheet'
    const responsePending = page.waitForResponse((response) => response.url().startsWith('http://localhost:9000' + path) && response.request().method() === 'GET')
    await page.getByRole('button', { name: format === 'csv' ? '导出 CSV' : '导出 XLSX' }).click()
    const [download, response] = await Promise.all([downloadPending, responsePending])
    expect(response.status()).toBe(200)
    expect(download.suggestedFilename()).toMatch(new RegExp(`^balance-sheet-\\d{6}\\.${format}$`))
    const pathName = await download.path()
    if (pathName) {
      const content = await readFile(pathName)
      if (format === 'csv') expect(content.subarray(0, 3)).toEqual(Buffer.from([0xef, 0xbb, 0xbf]))
      else expect(content.subarray(0, 2).toString()).toBe('PK')
    }
  }

  const coverage = await waitForApi(page, '/report/render/coverage', () => page.goto('/accounting/report-delivery'))
  const coverageBody = await coverage.json()
  expect(coverageBody.data.templateId).toBe('quant-cas-v1')
  expect(coverageBody.data.totalLines).toBeGreaterThan(0)
  await expect(page.getByRole('heading', { name: '模板覆盖与导出记录' })).toBeVisible()
  await expect(page.getByRole('button', { name: '保存模板' })).toHaveCount(0)
  await page.getByRole('tab', { name: '导出记录' }).click()
  await expect(page.locator('.el-tab-pane:visible .el-table__body tbody tr').first()).toBeVisible()

  await waitForApi(page, '/budget/query/page', () => page.goto('/accounting/budget'))
  await expect(page.getByRole('heading', { name: '预算执行' })).toBeVisible()
  await waitForApi(page, '/budget/variance/page', () => page.getByRole('tab', { name: '预算差异' }).click())

  await waitForApi(page, '/task/reconciliation/runs', () => page.goto('/accounting/reconciliation-runs'))
  await expect(page.getByRole('heading', { name: '批处理对账' })).toBeVisible()
  await waitForApi(page, '/task/reconciliation/results', () => page.getByRole('button', { name: '刷新', exact: true }).click())
  await expect(page.locator('.reconciliation-results .el-table__body tbody tr')).toHaveCount(4)
  const runButtons = page.getByRole('button', { name: '查看结果' })
  expect(await runButtons.count()).toBeGreaterThan(1)
  const results = await waitForApi(page, '/task/reconciliation/results', () => runButtons.nth(1).click())
  expect(results.url()).toContain('runId=')
  await page.getByRole('button', { name: '执行对账', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '执行批处理对账' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
