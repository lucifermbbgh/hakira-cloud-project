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

test('独立指标库和规则库展示真实序列、横截面证据与 EXIT 空态', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })
  await page.goto('/login')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())

  const seriesResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/series')
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '指标库', exact: true }).click()
  const series = await (await seriesResponse).json()
  expect(series.resultCode ?? series.code).toBe(0)
  expect(series.data.length).toBeGreaterThan(0)
  const metricPage = page.getByTestId('quant-metrics-page')
  const metrics = (await readApi(page, '/quant/metrics')).data
  await expect(metricPage).toBeVisible()
  await expect(metricPage).toContainText(metrics[0].metricCode)
  await expect(metricPage).toContainText(metrics[0].formula)
  await expect(metricPage.locator('.base-chart canvas')).toBeVisible()
  await expect(metricPage).toContainText('不是单指标独立排名')
  await expect(metricPage).toContainText('不能用规则运行状态代替指标计算任务')
  await expect(metricPage).toContainText('计算批次 ID')
  await expect(metricPage).toContainText('未提供')

  const cumulativeResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/series' && new URL(response.url()).searchParams.get('cumulative') === 'true')
  await page.getByText('累计和', { exact: true }).click()
  const cumulative = await (await cumulativeResponse).json()
  expect(cumulative.resultCode ?? cumulative.code).toBe(0)
  expect(cumulative.data.every((item: any) => item.cumulativeValue !== undefined)).toBe(true)
  await expect(metricPage).toContainText('不是复合累计收益')
  await page.screenshot({ path: 'test-results/quant-metrics.png', fullPage: true })

  const rules = (await readApi(page, '/quant/rules')).data
  const runResponse = page.waitForResponse((response) => /^\/quant\/runs\/[^/]+$/.test(new URL(response.url()).pathname))
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '规则库', exact: true }).click()
  const run = await (await runResponse).json()
  expect(run.resultCode ?? run.code).toBe(0)
  const rulePage = page.getByTestId('quant-rules-page')
  await expect(rulePage).toBeVisible()
  await expect(rulePage).toContainText('条件与参数')
  await expect(rulePage).toContainText('运行历史与命中证据')
  await expect(rulePage).toContainText(run.data.run.runId)
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^TRIGGER/ }).click()
  await expect(rulePage.locator('.quant-rule-library > .el-card').first().locator('tbody tr')).toHaveCount(rules.filter((item: any) => item.ruleType === 'TRIGGER').length)
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^EXIT/ }).click()
  await expect(rulePage).toContainText('当前没有独立 EXIT 规则实体')
  await expect(rulePage).toContainText('退出策略不等同于 EXIT 规则')
  const scoreRunResponse = page.waitForResponse((response) => /^\/quant\/runs\/[^/]+$/.test(new URL(response.url()).pathname))
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^SCORE/ }).click()
  expect((await scoreRunResponse).status()).toBe(200)
  await expect(rulePage.locator('.quant-run-grid')).toBeVisible()
  await page.screenshot({ path: 'test-results/quant-rules.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
