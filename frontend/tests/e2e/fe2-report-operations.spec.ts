import { readFile } from 'node:fs/promises'

import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) =>
    response.url().startsWith('http://localhost:9000' + path) && response.request().method() !== 'OPTIONS',
  )
  await action()
  const response = await pending
  const raw = await response.text()
  let body: { resultCode?: number; code?: number }
  try {
    body = JSON.parse(raw)
  } catch {
    body = {}
  }
  expect(response.status(), response.request().method() + ' ' + response.url() + ' => ' + raw).toBe(200)
  expect(body.resultCode ?? body.code, response.request().method() + ' ' + response.url() + ' => ' + raw).toBe(0)
  return response
}

test('FE-2 报表模板、CSV 导出与批处理对账只读冒烟', async ({ page }) => {
  const consoleErrors: string[] = []
  const pageErrors: string[] = []
  const downstreamRequests: string[] = []
  const mutationRequests: string[] = []
  page.on('console', (message) => {
    if (message.type() === 'error') consoleErrors.push(message.text())
  })
  page.on('pageerror', (error) => pageErrors.push(error.message))
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|8086)/.test(request.url())) downstreamRequests.push(request.url())
    const readOnly = request.url().endsWith('/login') || request.url().endsWith('/entry/search')
    if (!['GET', 'OPTIONS'].includes(request.method()) && !readOnly) mutationRequests.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/accounting/reports')
  await expect(page).toHaveURL(/\/login\?redirect=/)
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await expect(page).toHaveURL(/\/accounting\/reports/)
  await expect(page.getByRole('heading', { name: '报表中心' })).toBeVisible()

  const downloadPending = page.waitForEvent('download')
  const exportPending = page.waitForResponse((response) =>
    response.url().startsWith('http://localhost:9000/report/export/balance-sheet') && response.request().method() === 'GET',
  )
  await page.getByRole('button', { name: '导出当前报表' }).click()
  const [download, exportResponse] = await Promise.all([downloadPending, exportPending])
  expect(exportResponse.status()).toBe(200)
  expect(exportResponse.headers()['content-type']).toContain('text/csv')
  expect(download.suggestedFilename()).toMatch(/^balance-sheet-\d{6}\.csv$/)
  const path = await download.path()
  expect(path).not.toBeNull()
  if (path) {
    const content = await readFile(path)
    expect(content.subarray(0, 3)).toEqual(Buffer.from([0xef, 0xbb, 0xbf]))
    expect(content.toString('utf8')).toContain('项目')
  }

  const templatesResponse = await waitForApi(page, '/report/templates', () => page.goto('/accounting/report-templates'))
  expect((await templatesResponse.json()).data).toHaveLength(10)
  await expect(page.getByRole('heading', { name: '报表模板管理' })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(10)
  await page.getByRole('button', { name: '保存模板' }).click()
  await expect(page.getByRole('dialog', { name: '保存报表模板' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '保存报表模板' })).toHaveCount(0)

  await waitForApi(page, '/task/reconciliation/runs', () => page.goto('/accounting/reconciliation-runs'))
  await expect(page.getByRole('heading', { name: '批处理对账' })).toBeVisible()
  await waitForApi(page, '/task/reconciliation/results', () => page.getByRole('button', { name: '刷新', exact: true }).click())
  await expect(page.locator('.reconciliation-results .el-table__body tbody tr')).toHaveCount(4)
  await expect(page.getByText('凭证借贷不平', { exact: true })).toBeVisible()
  await expect(page.locator('.page-fade-enter-active')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/batch-reconciliation.png', fullPage: true })

  const runButtons = page.getByRole('button', { name: '查看结果' })
  expect(await runButtons.count()).toBeGreaterThan(1)
  const resultsResponse = await waitForApi(page, '/task/reconciliation/results', () => runButtons.nth(1).click())
  expect(resultsResponse.url()).toContain('runId=')

  await page.getByRole('button', { name: '执行对账', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '执行批处理对账' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '执行批处理对账' })).toHaveCount(0)

  expect(mutationRequests).toEqual([])
  expect(downstreamRequests).toEqual([])
  expect(pageErrors).toEqual([])
  expect(consoleErrors).toEqual([])
})
