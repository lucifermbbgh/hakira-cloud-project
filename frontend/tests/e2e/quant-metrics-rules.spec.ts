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

test('目录与独立详情分离，指标和规则均可往返并复核证据', async ({ page }) => {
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

  const metrics = (await readApi(page, '/quant/metrics')).data
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '指标库', exact: true }).click()
  const catalog = page.getByTestId('quant-metric-catalog')
  await expect(catalog).toBeVisible()
  await expect(catalog.locator('.base-chart')).toHaveCount(0)
  await expect(page.getByTestId('quant-metric-detail')).toHaveCount(0)
  await expect(catalog.locator('tbody tr')).toHaveCount(metrics.length)
  await catalog.getByPlaceholder('中文名称、代码、公式或说明').fill(metrics[0].metricName)
  await expect(catalog.locator('tbody tr')).toHaveCount(1)
  await page.screenshot({ path: 'test-results/quant-metric-catalog.png', fullPage: true })

  const seriesResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/series')
  await catalog.getByTestId(`metric-detail-${metrics[0].metricCode}`).click()
  const series = await (await seriesResponse).json()
  expect(series.resultCode ?? series.code).toBe(0)
  expect(series.data.length).toBeGreaterThan(0)
  await expect(page).toHaveURL(new RegExp(`/quant/research/metrics/${metrics[0].metricCode}$`))
  const metricPage = page.getByTestId('quant-metric-detail')
  await expect(metricPage).toBeVisible()
  await expect(metricPage).toContainText(metrics[0].metricCode)
  await expect(metricPage).toContainText('返回指标目录')
  await metricPage.getByRole('tab', { name: '真实定义', exact: true }).click()
  await expect(metricPage).toContainText(metrics[0].formula)
  await metricPage.getByRole('tab', { name: '参数化配置', exact: true }).click()

  const parameters = page.getByTestId('metric-parameter-editor')
  const windowInput = parameters.locator('input[type="number"]').first()
  await windowInput.fill('30')
  await windowInput.press('Tab')
  await expect(parameters.locator('textarea')).toHaveValue(/"windowDays": 30/)
  await expect(page.getByTestId('metric-save-instance')).toBeDisabled()
  const querySeriesResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/series')
  const queryDaysInput = parameters.locator('input[type="number"]').last()
  await queryDaysInput.fill('120')
  await queryDaysInput.press('Tab')
  expect((await querySeriesResponse).status()).toBe(200)
  await expect(metricPage.locator('.base-chart canvas')).toBeVisible()
  await expect(metricPage).toContainText('不是单指标独立排名')
  await expect(metricPage).toContainText('不能用规则运行状态代替指标计算任务')
  const cumulativeResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/metrics/series' && new URL(response.url()).searchParams.get('cumulative') === 'true')
  await page.getByText('累计和', { exact: true }).click()
  const cumulative = await (await cumulativeResponse).json()
  expect(cumulative.resultCode ?? cumulative.code).toBe(0)
  expect(cumulative.data.every((item: any) => item.cumulativeValue !== undefined)).toBe(true)
  await expect(metricPage).toContainText('不是复合累计收益')
  await expect(windowInput).toHaveValue('30')
  await expect(queryDaysInput).toHaveValue('120')
  await expect(parameters.locator('textarea')).toHaveValue(/"windowDays": 30/)
  await page.screenshot({ path: 'test-results/quant-metric-detail.png', fullPage: true })
  await page.getByRole('link', { name: '← 返回指标目录' }).click()
  await expect(catalog).toBeVisible()

  const rules = (await readApi(page, '/quant/rules')).data
  await openQuantMenu(page)
  await page.getByRole('menuitem', { name: '规则库', exact: true }).click()
  const ruleCatalog = page.getByTestId('quant-rules-page')
  await expect(ruleCatalog).toBeVisible()
  await expect(page.getByTestId('quant-rule-detail')).toHaveCount(0)
  await ruleCatalog.getByPlaceholder('中文名称、规则 ID 或描述').fill('医药基础筛选')
  await expect(ruleCatalog.locator('tbody tr')).toHaveCount(1)
  await page.screenshot({ path: 'test-results/quant-rule-catalog.png', fullPage: true })
  await ruleCatalog.getByTestId('rule-detail-QR-MED-TRIGGER-V1').click()
  const ruleDetail = page.getByTestId('quant-rule-detail')
  await expect(ruleDetail).toBeVisible()
  await expect(page).toHaveURL(/\/quant\/research\/rules\/QR-MED-TRIGGER-V1$/)
  await expect(ruleDetail).toContainText('医药基础筛选（触发式 v0.1）')
  await expect(ruleDetail).toContainText('条件与参数')
  await expect(ruleDetail).toContainText('查看该规则命中清单')
  await expect(ruleDetail).toContainText('查看该规则运行任务')
  await ruleDetail.getByRole('button', { name: '70', exact: true }).first().click()
  const dialog = page.locator('.el-dialog:visible')
  await expect(dialog).toContainText('Wilder RSI(14)')
  await expect(dialog).toContainText('未选择观测标的')
  await expect(dialog).toContainText('< 70')
  await expect(dialog.getByRole('link', { name: '打开完整指标页' })).toHaveAttribute('href', '/quant/research/metrics/RSI14')
  await dialog.locator('.el-dialog__headerbtn').click()
  await expect(dialog).toBeHidden()
  await page.screenshot({ path: 'test-results/quant-rule-detail.png', fullPage: true })
  await page.getByRole('link', { name: '← 返回规则目录' }).click()
  await expect(ruleCatalog).toBeVisible()
  await ruleCatalog.getByPlaceholder('中文名称、规则 ID 或描述').fill('')
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^TRIGGER/ }).click()
  await expect(ruleCatalog.locator('tbody tr')).toHaveCount(rules.filter((item: any) => item.ruleType === 'TRIGGER').length)
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^EXIT/ }).click()
  await expect(ruleCatalog).toContainText('当前没有独立 EXIT 规则实体')
  await page.getByTestId('rule-type-filter').locator('.el-radio-button').filter({ hasText: /^SCORE/ }).click()
  await expect(ruleCatalog.locator('tbody tr')).toHaveCount(rules.filter((item: any) => item.ruleType === 'SCORE').length)

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
