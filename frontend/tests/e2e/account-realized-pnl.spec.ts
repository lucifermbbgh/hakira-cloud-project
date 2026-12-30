import Decimal from 'decimal.js'
import dayjs from 'dayjs'
import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}
function sum(rows: Array<Record<string, any>>, key: string): string {
  return rows.reduce((total, row) => total.plus(row[key] ?? 0), new Decimal(0)).toFixed(2)
}
function money(value: string): string {
  return new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(value))
}

test('账户截至今日与指定区间实现盈亏独立于复盘样本统计', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/dashboard')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/\/dashboard/)
  const accountResponse = page.waitForResponse((response) => new URL(response.url()).pathname === '/trade/pnl/daily' && new URL(response.url()).searchParams.get('accountId') === 'SIM-QTEST-01')
  await page.locator('.filter-card .el-select').click()
  await page.getByRole('option', { name: /SIM-QTEST-01/ }).click()
  expect((await accountResponse).status()).toBe(200)
  const today = dayjs().format('YYYY-MM-DD')
  const allRows = (await readApi(page, `/trade/pnl/daily?accountId=SIM-QTEST-01&toDate=${today}`)).data
  const overview = page.getByTestId('account-realized-pnl')
  await expect(overview).toBeVisible()
  await expect(overview).toContainText('累计已实现净盈亏')
  await expect(overview).toContainText(money(sum(allRows, 'netPnl')))
  await expect(overview).toContainText(money(sum(allRows, 'fees')))
  await expect(overview).toContainText(`查询区间：最早记录 至 ${today}`)
  await expect(overview).toContainText(`实际记录：${allRows[0].tradeDate} 至 ${allRows.at(-1).tradeDate}`)
  await expect(overview).toContainText('不含持仓浮动盈亏')
  const datasets = (await readApi(page, '/market/datasets?dataType=DAILY')).data
  const marketAsOf = datasets.reduce((latest: string, item: any) => item.dateTo && item.dateTo > latest ? item.dateTo : latest, '')
  await expect(page.getByTestId('dashboard-valuation-asof')).toContainText(`DAILY 数据集 asOf ${marketAsOf}`)
  await page.screenshot({ path: 'test-results/account-realized-pnl-dashboard.png', fullPage: true })

  await page.goto('/quant/research/decisions?type=BUY')
  const filter = page.locator('.filter-card')
  const accounts = (await readApi(page, '/trade/accounts')).data
  const account = accounts.find((item: any) => (item.accountId ?? item.account_id) === 'SIM-QTEST-01')
  const accountName = account?.name ?? account?.accountName ?? account?.account_name
  expect(accountName).toBeTruthy()
  await filter.locator('.el-form-item').filter({ hasText: '账户' }).locator('.el-select').click()
  await page.getByRole('option', { name: accountName, exact: true }).click()
  const range = filter.locator('.el-form-item').filter({ hasText: '统计区间' })
  await range.locator('input').first().fill('2026-12-01')
  await range.locator('input').last().fill('2026-12-17')
  await range.locator('input').last().press('Enter')
  const rangeResponse = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.pathname === '/trade/pnl/daily' && url.searchParams.get('fromDate') === '2026-12-01' && url.searchParams.get('toDate') === '2026-12-17'
  })
  await filter.getByRole('button', { name: '查询', exact: true }).click()
  expect((await rangeResponse).status()).toBe(200)
  const rangeRows = (await readApi(page, '/trade/pnl/daily?accountId=SIM-QTEST-01&fromDate=2026-12-01&toDate=2026-12-17')).data
  await expect(overview).toContainText('查询区间：2026-12-01 至 2026-12-17')
  await expect(overview).toContainText(money(sum(rangeRows, 'netPnl')))
  await expect(overview).toContainText(money(sum(rangeRows, 'fees')))
  await expect(page.getByTestId('review-sample-stats')).toContainText('仅统计已生成复盘的样本')
  await expect(overview).toContainText('与“复盘样本统计”是不同口径，不相加')
  await page.screenshot({ path: 'test-results/decision-pnl-separated.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
