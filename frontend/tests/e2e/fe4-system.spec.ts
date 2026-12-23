import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => response.url().startsWith('http://localhost:9000' + path) && response.request().method() !== 'OPTIONS')
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  const body = await response.json()
  expect(body.resultCode ?? body.code).toBe(0)
  return response
}

test('FE-4 系统权限与字典真实网关只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(request.url())
  })
  await page.goto('/system/users')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await expect(page.getByRole('heading', { name: '用户与角色' })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(1)
  await expect(page.getByText('管理员', { exact: true }).first()).toBeVisible()
  await expect(page.locator('body')).not.toContainText('$2a$')
  await expect(page.locator('body')).not.toContainText('password')
  await page.getByRole('button', { name: '分配角色' }).click()
  await expect(page.getByRole('dialog', { name: '分配用户角色' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()

  const roles = await waitForApi(page, '/rbac/roles', () => page.goto('/system/roles'))
  expect((await roles.json()).data).toHaveLength(4)
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(4)
  await page.getByRole('button', { name: '新建角色' }).click()
  await expect(page.getByRole('dialog', { name: '新建角色' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await page.getByRole('button', { name: '权限', exact: true }).first().click()
  await expect(page.getByRole('dialog', { name: '分配角色权限' })).toBeVisible()
  expect(await page.locator('.permission-grid .el-checkbox').count()).toBeGreaterThanOrEqual(23)
  await expect(page.getByText('TRADE_ORDER', { exact: true })).toBeVisible()
  await expect(page.getByText('TRADE_ACCOUNT', { exact: true })).toBeVisible()
  await expect(page.getByText('TRADE_STRATEGY', { exact: true })).toBeVisible()
  await expect(page.getByText('QUANT_MANAGE', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()

  await waitForApi(page, '/subject/list', () => page.goto('/system/dictionaries'))
  await expect(page.getByRole('tab', { name: '会计科目（82）' })).toBeVisible()
  await page.getByRole('tab', { name: /辅助核算（\d+）/ }).click()
  await expect(page.getByText('CASH_FLOW', { exact: true })).toBeVisible()
  await page.getByRole('tab', { name: /交易标的（\d+）/ }).click()
  await expect(page.getByText('浦发银行', { exact: true })).toBeVisible()
  await page.getByRole('tab', { name: /模拟账户（\d+）/ }).click()
  await expect(page.getByText('SIM-001', { exact: true })).toBeVisible()

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
