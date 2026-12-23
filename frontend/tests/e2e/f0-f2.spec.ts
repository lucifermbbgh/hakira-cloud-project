import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) =>
    response.url().startsWith('http://localhost:9000' + path) && response.request().method() !== 'OPTIONS',
  )
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  const body = await response.json()
  expect(body.resultCode ?? body.code, response.request().method() + ' ' + response.url() + ' => ' + JSON.stringify(body)).toBe(0)
  return response
}

test('F0-F2 真实网关冒烟与认证守卫', async ({ page, request }) => {
  const consoleErrors: string[] = []
  const pageErrors: string[] = []
  const downstreamRequests: string[] = []
  page.on('console', (message) => {
    if (message.type() === 'error') consoleErrors.push(message.text())
  })
  page.on('pageerror', (error) => pageErrors.push(error.message))
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040)/.test(request.url())) downstreamRequests.push(request.url())
  })
  await page.clock.install({ time: new Date('2026-03-15T09:00:00+08:00') })

  await page.goto('/trade/positions')
  await expect(page).toHaveURL(/\/login\?redirect=/)
  await expect(page.getByRole('heading', { name: '欢迎登录' })).toBeVisible()

  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await expect(page).toHaveURL(/\/trade\/positions/)
  await expect(page.getByRole('heading', { name: '持仓与 T+1 可卖数量' })).toBeVisible()
  await expect(page.getByText('510300', { exact: true }).first()).toBeVisible()
  await expect(page.getByText('600000', { exact: true }).first()).toBeVisible()

  await page.goto('/dashboard')
  await expect(page.getByRole('heading', { name: '交易驾驶舱' })).toBeVisible()
  await expect(page.getByText('可用现金', { exact: true })).toBeVisible()
  await expect(page.getByText('账户总权益', { exact: true })).toBeVisible()
  await expect(page.locator('.metric-card__value .money-text').first()).not.toHaveText('--')
  await expect(page.getByText('资产 = 负债 + 所有者权益')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/dashboard.png', fullPage: true })

  await page.goto('/trade/reconcile')
  await expect(page.getByRole('heading', { name: '每日对账' })).toBeVisible()
  await expect(page.locator('.reconcile-item')).toHaveCount(3)
  await expect(page.locator('.reconcile-item').getByText('已平账', { exact: true })).toHaveCount(3)

  let searchResponse: Response
  await page.goto('/accounting/vouchers')
  await expect(page.getByRole('heading', { name: '凭证工作台' })).toBeVisible()
  await expect(page.locator('.voucher-link').first()).toBeVisible()
  searchResponse = await waitForApi(page, '/entry/search', () =>
    page.locator('.el-pagination li.number').filter({ hasText: /^2$/ }).click(),
  )
  expect((await searchResponse.json()).data.page).toBe(2)
  await expect(page.locator('.el-table__body .el-tag').first()).toBeVisible()
  await expect(page.locator('.el-table__body .el-tag').first()).toContainText('已入账')
  await page.screenshot({ path: 'test-results/vouchers.png', fullPage: true })

  await page.locator('.voucher-link').first().click()
  await expect(page).toHaveURL(/\/accounting\/vouchers\/\d+/)
  await expect(page.getByRole('heading', { name: '凭证详情' })).toBeVisible()
  await expect(page.locator('.detail-lines-card .panel-title')).toContainText('会计分录')
  expect(await page.locator('.detail-lines-card tbody tr').count()).toBeGreaterThan(0)

  await page.goto('/accounting/vouchers')
  await expect(page.locator('.voucher-link').first()).toBeVisible()
  await page.getByRole('button', { name: '录入凭证' }).click()
  await expect(page.getByRole('dialog', { name: '录入凭证' })).toBeVisible()
  expect(await page.locator('.voucher-lines-table tbody tr').count()).toBeGreaterThanOrEqual(2)
  await page.getByRole('button', { name: '取消' }).click()
  await expect(page.getByRole('dialog')).toHaveCount(0)

  await page.goto('/accounting/ledger')
  await expect(page.getByRole('heading', { name: '账簿中心' })).toBeVisible()
  await page.getByRole('tab', { name: '明细账' }).click()
  await page.locator('.report-filter .el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '1002 银行存款' }).click()
  const detailResponse = await waitForApi(page, '/report/detail-ledger', () =>
    page.getByRole('button', { name: '查询', exact: true }).click(),
  )
  expect((await detailResponse.json()).data.length).toBeGreaterThan(0)
  await expect(page.locator('.el-tab-pane:visible tbody tr').first()).toBeVisible()

  const journalResponse = await waitForApi(page, '/report/journal', () =>
    page.getByRole('tab', { name: '日记账' }).click(),
  )
  expect((await journalResponse.json()).data.length).toBeGreaterThan(0)

  await page.goto('/accounting/reports')
  await expect(page.getByText('资产总计', { exact: true })).toBeVisible()
  const incomeResponse = await waitForApi(page, '/report/income-statement', () =>
    page.getByRole('tab', { name: '利润表' }).click(),
  )
  expect((await incomeResponse.json()).data).toHaveProperty('netProfit')
  await expect(page.getByText('四、净利润', { exact: true })).toBeVisible()
  const cashResponse = await waitForApi(page, '/report/cash-flow', () =>
    page.getByRole('tab', { name: '现金流量表' }).click(),
  )
  expect((await cashResponse.json()).data).toHaveProperty('netIncrease')
  await expect(page.getByText('现金及现金等价物净增加额', { exact: true })).toBeVisible()

  expect(downstreamRequests).toEqual([])
  expect(pageErrors).toEqual([])
  expect(consoleErrors).toEqual([])

  const loginResponse = await request.post('http://localhost:9000/login', {
    form: { username: 'admin', password: 'admin123' },
  })
  expect(loginResponse.status()).toBe(200)
  await page.evaluate(() => localStorage.setItem('hakira-ledger.token', 'expired-test-token'))
  await page.reload()
  await expect(page).toHaveURL(/\/login\?redirect=/)
  await expect(page.getByRole('heading', { name: '欢迎登录' })).toBeVisible()
})
