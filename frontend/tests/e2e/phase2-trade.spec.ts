import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === path && response.request().method() !== 'OPTIONS'
  })
  await action()
  const response = await pending
  const raw = await response.text()
  expect(response.status(), raw).toBe(200)
  const body = JSON.parse(raw)
  expect(body.resultCode ?? body.code, raw).toBe(0)
  return response
}

function monitor(page: Page): { writes: string[]; errors: string[]; downstream: string[] } {
  const state = { writes: [] as string[], errors: [] as string[], downstream: [] as string[] }
  page.on('pageerror', (error) => state.errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') state.errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|8085|8086)/.test(request.url())) state.downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) state.writes.push(`${request.method()} ${request.url()}`)
  })
  return state
}

test('二期策略、多账户与委托执行只读验收', async ({ page }) => {
  const state = monitor(page)
  await page.goto('/trade/strategies')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await page.goto('/trade/strategies')
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(7)
  await page.locator('.strategy-run-link').first().click()
  await expect(page.getByRole('heading', { name: '策略运行详情' })).toBeVisible()
  await expect(page.locator('canvas').first()).toBeVisible()
  await expect(page.locator('.panel-title').filter({ hasText: '策略与基准净值' })).toBeVisible()
  await page.getByRole('tab', { name: /成交明细/ }).click()
  await expect(page.locator('.el-tab-pane:visible tbody tr').first()).toBeVisible()
  await page.getByRole('tab', { name: /决策明细/ }).click()
  await expect(page.locator('.el-tab-pane:visible tbody tr').first()).toBeVisible()
  await page.screenshot({ path: 'test-results/phase2-strategy.png', fullPage: true })

  await waitForApi(page, '/trade/positions', () => page.goto('/trade/positions'))
  await page.locator('.filter-card .el-select').click()
  const accountResponse = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === '/trade/positions' && url.searchParams.get('accountId') === 'SIM-ACCT-02'
  })
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'SIM-ACCT-02' }).click()
  expect((await accountResponse).status()).toBe(200)
  await expect(page.getByText('19400', { exact: true }).first()).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr')).toHaveCount(1)

  await waitForApi(page, '/trade/orders', () => page.goto('/trade/orders'))
  await expect(page.getByText('委托/成交/剩余', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '新建委托' }).click()
  await expect(page.getByRole('dialog', { name: '新建委托' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await page.getByRole('button', { name: '按日撮合' }).click()
  await expect(page.getByRole('dialog', { name: '按日撮合' })).toBeVisible()
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await page.locator('.el-table__body .entry-id').first().click()
  await expect(page.locator('.el-drawer')).toBeVisible()
  await page.locator('.el-drawer__close-btn').click()

  expect(state.writes).toEqual([])
  expect(state.errors).toEqual([])
  expect(state.downstream).toEqual([])
})

test('二期行情、组合、运营与存证只读验收', async ({ page }) => {
  const state = monitor(page)
  await page.goto('/trade/market')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await waitForApi(page, '/market/bars/daily', () => page.goto('/trade/market'))
  await expect(page.getByRole('heading', { name: '行情研究与数据批次' })).toBeVisible()
  await expect(page.locator('canvas').first()).toBeVisible()
  await expect(page.getByText('沪深300ETF华泰柏瑞', { exact: true }).first()).toBeVisible()

  await waitForApi(page, '/trade/portfolio', () => page.goto('/trade/portfolios'))
  await expect(page.getByRole('heading', { name: '组合与风控' })).toBeVisible()
  await expect(page.getByText('目标权重 vs 当前持仓', { exact: true })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()

  await waitForApi(page, '/trade/ops/overview', () => page.goto('/trade/operations'))
  await expect(page.getByRole('heading', { name: '交易运营与操作流水' })).toBeVisible()
  await expect(page.getByText('委托状态分布', { exact: true })).toBeVisible()
  await expect(page.locator('.panel-title').filter({ hasText: '操作流水' })).toContainText('限量接口无 total')
  await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()

  const verification = await waitForApi(page, '/chain/verify', () => page.goto('/audit/chain'))
  expect(JSON.parse(await verification.text()).data.valid).toBe(true)
  await expect(page.getByRole('heading', { name: '链上存证与完整性校验' })).toBeVisible()
  await expect(page.locator('.el-table__body tbody tr').first()).toBeVisible()
  await expect(page.getByText('链完整性与已存证数据哈希校验全部通过', { exact: true })).toBeVisible()

  expect(state.writes).toEqual([])
  expect(state.errors).toEqual([])
  expect(state.downstream).toEqual([])
})
