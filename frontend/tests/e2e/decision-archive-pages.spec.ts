import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}

async function openSecondPage(page: Page, path: string, listSelector: string, idKey: string): Promise<void> {
  const list = page.locator(listSelector)
  const firstBody = (await readApi(page, `${path}?page=1&size=20`)).data
  await expect(list.locator('.el-table__body tbody tr')).toHaveCount(firstBody.items.length)
  expect(firstBody.items.length).toBeLessThanOrEqual(20)
  expect(firstBody.totalPages).toBeGreaterThan(1)
  await expect(list.locator('.el-pagination')).toBeVisible()
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.pathname === path && url.searchParams.get('page') === '2' && url.searchParams.get('size') === '20'
  })
  await list.locator('.el-pager li').filter({ hasText: /^2$/ }).click()
  expect((await pending).status()).toBe(200)
  const secondBody = (await readApi(page, `${path}?page=2&size=20`)).data
  await expect(list.locator('.el-table__body tbody tr')).toHaveCount(secondBody.items.length)
  if (idKey === 'decisionId') await expect(list.locator(`[data-decision-id="${secondBody.items[0][idKey]}"]`)).toBeVisible()
  else await expect(list.locator('.el-table__body tbody tr').first()).toContainText(secondBody.items[0][idKey])
  expect(secondBody.items[0][idKey]).not.toBe(firstBody.items[0][idKey])
  await expect(list).toContainText(`共 ${secondBody.total} 条`)
  await expect(list).toContainText(`第 ${secondBody.page} / ${secondBody.totalPages} 页`)
}

test('买入与卖出档案使用真实服务端分页且不在列表下堆详情', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/quant/research/decisions?type=BUY')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/type=BUY/)
  await expect(page.locator('.decision-list-card .el-table__body tbody tr').first()).toBeVisible()
  await openSecondPage(page, '/quant/decisions/page', '.decision-list-card', 'decisionId')
  await expect(page.locator('.decision-detail-card')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/buy-decision-page2.png', fullPage: true })

  await page.getByRole('tab', { name: '卖出决策档案', exact: true }).click()
  await expect(page.locator('.exit-list-card .el-table__body tbody tr').first()).toBeVisible()
  await openSecondPage(page, '/quant/exit-decisions/page', '.exit-list-card', 'exitDecisionId')
  await expect(page.getByTestId('exit-decision-detail')).toHaveCount(0)
  await page.screenshot({ path: 'test-results/sell-decision-page2.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
