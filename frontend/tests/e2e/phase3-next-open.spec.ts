import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

import { openQuantMenu } from './navigation'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Record<string, any>> {
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === path && response.request().method() !== 'OPTIONS'
  })
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  if (path === '/login') return {}
  const body = await readApi(page, path)
  expect(body.resultCode ?? body.code).toBe(0)
  return body
}

test('PHASE3-01 NEXT_OPEN 表单、legacy 与真实日历只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/trade/orders')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await waitForApi(page, '/trade/orders', () => page.goto('/trade/orders'))
  await expect(page.locator('.el-table__body tbody tr').first()).toContainText('历史兼容')

  const portfolios = page.waitForResponse((response) => new URL(response.url()).origin === 'http://localhost:9000' && new URL(response.url()).pathname === '/trade/portfolio')
  const calendar = page.waitForResponse((response) => new URL(response.url()).origin === 'http://localhost:9000' && new URL(response.url()).pathname === '/market/calendar')
  await page.getByRole('button', { name: '新建委托' }).click()
  const dialog = page.getByRole('dialog', { name: '新建委托' })
  await expect(dialog).toBeVisible()
  const portfolioBody = await (await portfolios).json()
  expect(portfolioBody.resultCode ?? portfolioBody.code).toBe(0)
  const calendarBody = await (await calendar).json()
  const latest = calendarBody.data.filter((item: { isOpen: number }) => item.isOpen === 1).at(-1)
  const signalInput = dialog.locator('.el-form-item').filter({ hasText: '信号日（使用收盘后数据）' }).locator('input')
  const nextInput = dialog.locator('.el-form-item').filter({ hasText: '下一交易日（真实日历）' }).locator('input')
  await expect(signalInput).toHaveValue(latest.tradeDate)
  await expect(nextInput).toHaveValue(latest.nextTradeDate)
  await expect(dialog.locator('.el-form-item').filter({ hasText: '执行口径' }).locator('.is-disabled')).toHaveCount(1)
  await expect(dialog.locator('.el-form-item').filter({ hasText: '有效期' }).locator('.is-disabled')).toHaveCount(1)
  await expect(dialog.getByRole('button', { name: '提交委托' })).toBeDisabled()

  await dialog.locator('.el-form-item').filter({ hasText: '投资组合（归属账户）' }).locator('.el-select').click()
  await expect(page.locator('.el-select-dropdown__item:visible')).toHaveCount(2)
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'PF-PAPER' }).click()
  await expect(dialog.getByRole('button', { name: '提交委托' })).toBeEnabled()

  const accountSelect = dialog.locator('.el-form-item').filter({ hasText: '账户' }).first().locator('.el-select')
  await accountSelect.click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '量化对照-AI' }).click()
  const hasActivePortfolio = portfolioBody.data.some((item: any) => item.accountId === 'SIM-QTEST-01' && item.status === 'ACTIVE')
  if (hasActivePortfolio) {
    await expect(dialog).toContainText('量化对照-AI-2026-12回补')
    await expect(dialog.getByRole('button', { name: '提交委托' })).toBeEnabled()
  } else {
    await expect(dialog).toContainText('该账户暂无可用 ACTIVE 组合')
    await expect(dialog.getByRole('button', { name: '提交委托' })).toBeDisabled()
  }
  await accountSelect.click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: '模拟账户01' }).click()
  await dialog.locator('.el-form-item').filter({ hasText: '投资组合（归属账户）' }).locator('.el-select').click()
  await page.locator('.el-select-dropdown__item:visible').filter({ hasText: 'PF-PAPER' }).click()
  await expect(dialog.getByRole('button', { name: '提交委托' })).toBeEnabled()

  const nextCalendar = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === '/market/calendar' && url.searchParams.get('start') === '2026-12-18'
  })
  await signalInput.fill('2026-12-18')
  await signalInput.press('Enter')
  await nextCalendar
  await expect(nextInput).toHaveValue('2026-12-21')
  await page.screenshot({ path: 'test-results/phase3-next-open.png' })
  await dialog.getByRole('button', { name: '取消', exact: true }).click()

  const firstOrderId = await page.locator('.el-table__body .entry-id').first().textContent()
  const detailBody = await waitForApi(page, `/trade/orders/${firstOrderId}`, () => page.locator('.el-table__body .entry-id').first().click())
  const drawer = page.locator('.el-drawer')
  await expect(drawer).toBeVisible()
  await expect(drawer).toContainText('历史兼容')
  expect(detailBody.data.executionPolicy).toBeFalsy()
  expect(detailBody.data.signalDate).toBeFalsy()
  if (detailBody.data.fills.length) {
    await expect(drawer).toContainText(detailBody.data.fills[0].tradeTime.slice(11, 19))
  }
  await page.locator('.el-drawer__close-btn').click()

  await waitForApi(page, '/quant/rules', () => page.goto('/quant/research'))
  await openQuantMenu(page)
  await waitForApi(page, '/quant/decisions/page', () => page.getByRole('menuitem', { name: '决策与复盘', exact: true }).click())
  const largePage = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/decisions/page' && new URL(response.url()).searchParams.get('size') === '100')
  await page.locator('.decision-list-card .el-pagination .el-select').click()
  await page.getByRole('option', { name: '100条/页' }).click()
  expect((await largePage).status()).toBe(200)
  await waitForApi(page, '/quant/decisions/QD-20261223224905901357', () => page.locator('.decision-list-card tbody tr').filter({ hasText: 'QD-20261223224905901357' }).click())
  await page.getByRole('tab', { name: 'T+1 预览', exact: true }).click()
  const previewPanel = page.getByRole('tabpanel', { name: 'T+1 预览' })
  await expect(previewPanel.getByLabel('预览交易日')).toHaveValue('2026-12-23')
  await expect(previewPanel.getByRole('button', { name: '生成只读预览' })).toBeEnabled()
  await expect(previewPanel.locator('.el-alert--error')).toHaveCount(0)

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
