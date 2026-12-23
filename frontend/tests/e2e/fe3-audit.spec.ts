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
  expect(body.resultCode ?? body.code, response.request().method() + ' ' + response.url()).toBe(0)
  return response
}

test('FE-3 审计真实网关只读冒烟', async ({ page }) => {
  const consoleErrors: string[] = []
  const pageErrors: string[] = []
  const downstreamRequests: string[] = []
  const businessWrites: string[] = []
  page.on('console', (message) => {
    if (message.type() === 'error') consoleErrors.push(message.text())
  })
  page.on('pageerror', (error) => pageErrors.push(error.message))
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040)/.test(request.url())) downstreamRequests.push(request.url())
    const isReadOnlyPost = request.url().endsWith('/entry/search')
    if (request.method() !== 'GET' && request.method() !== 'OPTIONS' && !request.url().endsWith('/login') && !isReadOnlyPost) {
      businessWrites.push(`${request.method()} ${request.url()}`)
    }
  })

  await page.goto('/audit/dashboard')
  await expect(page).toHaveURL(/\/login\?redirect=/)
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await expect(page).toHaveURL(/\/audit\/dashboard/)
  await expect(page.getByRole('heading', { name: '审计看板' })).toBeVisible()
  await expect(page.getByText('累计命中', { exact: true })).toBeVisible()
  await expect(page.getByText('最近跑批', { exact: true }).first()).toBeVisible()
  await page.screenshot({ path: 'test-results/audit-dashboard.png', fullPage: true })

  await page.getByRole('button', { name: '手动跑批' }).click()
  await expect(page.getByRole('dialog', { name: '手动执行审计' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.getByRole('dialog', { name: '手动执行审计' })).toHaveCount(0)

  const rulesResponse = await waitForApi(page, '/audit/rules', () => page.goto('/audit/rules'))
  expect((await rulesResponse.json()).data).toHaveLength(8)
  await expect(page.getByRole('heading', { name: '审计规则目录' })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(8)
  await expect(page.getByText('BIG_AMOUNT', { exact: true })).toBeVisible()

  await page.goto('/audit/findings')
  await expect(page.getByRole('heading', { name: '异常命中' })).toBeVisible()
  await page.locator('.filter-form .el-select').first().click()
  const findingsResponse = await waitForApi(page, '/audit/findings', () =>
    page.locator('.el-select-dropdown__item:visible').filter({ hasText: /^待处置$/ }).click(),
  )
  expect(findingsResponse.url()).toContain('status=OPEN')
  const findingsBody = await findingsResponse.json()
  if (findingsBody.data.length === 0) {
    await expect(page.getByText('当前筛选条件下没有审计命中', { exact: true })).toBeVisible()
  } else {
    await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()
  }

  const runsResponse = await waitForApi(page, '/audit/runs', () => page.goto('/audit/runs'))
  expect((await runsResponse.json()).data.length).toBeGreaterThan(0)
  await expect(page.getByRole('heading', { name: '审计跑批历史' })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()
  await expect(page.getByText('已完成', { exact: true }).first()).toBeVisible()

  const logsResponse = await waitForApi(page, '/audit/logs/page', () => page.goto('/audit/logs'))
  expect((await logsResponse.json()).data.total).toBeGreaterThan(20)
  await expect(page.getByRole('heading', { name: '操作审计日志' })).toBeVisible()
  const secondPage = await waitForApi(page, '/audit/logs/page', () =>
    page.locator('.el-pagination li.number').filter({ hasText: /^2$/ }).click(),
  )
  expect((await secondPage.json()).data.page).toBe(2)
  await expect(page).toHaveURL(/page=2/)

  await page.goto('/accounting/vouchers')
  await expect(page.locator('.voucher-link').first()).toBeVisible()
  await page.locator('.voucher-link').first().click()
  await expect(page.getByRole('heading', { name: '凭证详情' })).toBeVisible()
  const traceResponse = await waitForApi(page, '/audit/trace/', () =>
    page.getByRole('button', { name: '全链路追溯' }).click(),
  )
  expect((await traceResponse.json()).data.lines.length).toBeGreaterThan(0)
  await expect(page.getByRole('heading', { name: '凭证全链路追溯' })).toBeVisible()
  await expect(page.locator('.detail-lines-card tbody tr').first()).toBeVisible()
  await expect(page.locator('.page-fade-enter-active')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/audit-trace.png', fullPage: true })

  expect(businessWrites).toEqual([])
  expect(downstreamRequests).toEqual([])
  expect(pageErrors).toEqual([])
  expect(consoleErrors).toEqual([])
})
