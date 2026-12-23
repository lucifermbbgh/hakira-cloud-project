import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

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

test('FE-1 交易工作台真实网关只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(request.url())
  })
  await page.goto('/dashboard')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  const account = await waitForApi(page, '/trade/account', () => page.reload())
  const rawAccount = await account.text()
  expect(rawAccount).toContain('totalEquity')
  const accountBody = JSON.parse(rawAccount)
  const equity = Number(accountBody.data.totalEquity).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
  await expect(page.getByText(equity, { exact: true }).first()).toBeVisible()
  const pnl = await waitForApi(page, '/trade/pnl/daily', () => page.reload())
  expect((await pnl.json()).data.length).toBeGreaterThan(0)
  await expect(page.locator('canvas').first()).toBeVisible()

  const fills = await waitForApi(page, '/trade/fills', () => page.goto('/trade/fills'))
  expect((await fills.json()).data.total).toBeGreaterThan(20)
  await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()
  const fillsPage2 = await waitForApi(page, '/trade/fills', () => page.locator('.el-pagination li.number').filter({ hasText: /^2$/ }).click())
  expect((await fillsPage2.json()).data.page).toBe(2)

  const orders = await waitForApi(page, '/trade/orders', () => page.goto('/trade/orders'))
  expect((await orders.json()).data.total).toBeGreaterThan(20)
  await expect(page.getByText('已成交', { exact: true }).first()).toBeVisible()
  const ordersPage2 = await waitForApi(page, '/trade/orders', () => page.locator('.el-pagination li.number').filter({ hasText: /^2$/ }).click())
  expect((await ordersPage2.json()).data.page).toBe(2)

  const detail = await waitForApi(page, '/trade/reconcile/detail', () => page.goto('/trade/reconcile'))
  const detailBody = await detail.json()
  expect(detailBody.data.rows.length).toBeGreaterThan(0)
  expect(detailBody.data.allMatched).toBe(true)
  await expect(page.locator('.panel-title').filter({ hasText: '标的对账明细' })).toBeVisible()
  await expect(page.getByText('浦发银行', { exact: true }).first()).toBeVisible()

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
