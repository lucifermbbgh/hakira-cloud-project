import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}
function money(value: number): string { return new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(value) }

test('持仓与估值页按选中账户显示真实现金概览', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })
  await page.goto('/trade/positions')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/\/trade\/positions/)
  const accountResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/trade/account' && new URL(response.url()).searchParams.get('accountId') === 'SIM-QTEST-01')
  await page.locator('.filter-card .el-select').click()
  await page.getByRole('option', { name: /SIM-QTEST-01/ }).click()
  expect((await accountResponse).status()).toBe(200)
  const body = (await readApi(page, '/trade/account?accountId=SIM-QTEST-01')).data
  const overview = page.getByTestId('account-cash-overview')
  await expect(overview).toBeVisible()
  await expect(overview).toContainText('可用现金')
  await expect(overview).toContainText(money(body.cashAvailable))
  await expect(overview).toContainText(money(body.totalEquity))
  await expect(overview).toContainText(money(body.marketValue))
  await expect(overview).toContainText(money(body.initialCash))
  await expect(overview).toContainText(money(body.positionCost))
  await expect(overview).toContainText(`持仓标的数 ${body.positionCount}`)
  await expect(overview).toContainText('SIM-QTEST-01')
  const positionsBody = (await readApi(page, '/trade/positions?accountId=SIM-QTEST-01')).data
  expect(body.positionCount).toBe(positionsBody.length)
  expect(positionsBody.every((item: any) => Number(item.quantity) > 0)).toBe(true)
  await expect(page.locator('.position-table .el-table__body tbody tr')).toHaveCount(positionsBody.length)
  const datasets = (await readApi(page, '/market/datasets?dataType=DAILY')).data
  const marketAsOf = datasets.reduce((latest: string, item: any) => item.dateTo && item.dateTo > latest ? item.dateTo : latest, '')
  await expect(page.getByTestId('position-valuation-asof')).toContainText(`DAILY 数据集 asOf ${marketAsOf}`)
  await expect(page.getByTestId('position-valuation-asof')).toContainText('仅展示持仓数量大于 0 的标的')
  await page.screenshot({ path: 'test-results/account-cash-overview.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
