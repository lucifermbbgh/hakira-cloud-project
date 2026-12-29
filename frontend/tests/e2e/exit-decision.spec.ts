import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}

test('独立 SELL 决策档案展示退出判断、等待复核与真实执行', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })
  const exitId = 'EXD-20261229151114038DCF8'
  const parentId = 'QD-20261228230511446896'
  await page.goto('/quant/research/decisions?type=SELL')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/type=SELL/)
  const list = page.locator('.exit-list-card')
  await expect(list.locator('.el-table__body tbody tr').first()).toBeVisible()
  const listBody = (await readApi(page, '/quant/exit-decisions?page=1&size=20')).data
  const listRows = Array.isArray(listBody) ? listBody : listBody.items
  await expect(list.locator('.el-table__body tbody tr')).toHaveCount(listRows.length)
  expect(listRows.length).toBeLessThanOrEqual(20)
  await expect(page.getByTestId('exit-decision-detail')).toHaveCount(0)
  if (Array.isArray(listBody)) await expect(list).toContainText('完整分页待契约')
  else {
    await expect(list).toContainText(`共 ${listBody.total} 条`)
    await expect(list.locator('.el-pagination')).toBeVisible()
  }
  await page.screenshot({ path: 'test-results/exit-decision-list.png', fullPage: true })

  await page.goto('/quant/research/decisions?type=SELL&exitDecisionId=' + exitId)
  const detail = page.getByTestId('exit-decision-detail')
  await expect(detail).toBeVisible()
  const body = (await readApi(page, `/quant/exit-decisions/${exitId}`)).data
  await expect(detail).toContainText(exitId)
  await expect(detail).toContainText(parentId)
  await expect(detail).toContainText('云南白药')
  await expect(detail).toContainText('费后止盈')
  await expect(detail).toContainText('0.71%')
  await expect(detail).toContainText('不是最终持有结论')
  await expect(detail).toContainText('实际执行证据')
  await expect(detail).toContainText(`委托 ${body.execution.orders.length} · 成交 ${body.execution.fills.length}`)
  await expect(detail).toContainText('盘中止损/止盈或时间退出复核')
  await expect(detail.locator('.el-table').first().locator('.el-table__body tbody tr')).toHaveCount(body.items.length)
  await page.screenshot({ path: 'test-results/exit-decision-archive.png', fullPage: true })

  await page.getByRole('tab', { name: '委托与成交', exact: true }).click()
  await expect(detail).toContainText(body.execution.orders[0].orderId)
  await expect(detail).toContainText(body.execution.fills[0].fillId)
  await expect(detail).toContainText('SELL')
  await expect(detail).toContainText('父 BUY decisionId')

  await page.getByRole('link', { name: `查看父买入决策 ${parentId}` }).click()
  await expect(page).toHaveURL(new RegExp(`type=BUY&decisionId=${parentId}`))
  await expect(page.locator('.decision-detail-card')).toContainText(parentId)
  await page.keyboard.press('Escape')
  await page.getByRole('tab', { name: '卖出决策档案', exact: true }).click()
  await expect(detail).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(detail).toHaveCount(0)
  await page.getByRole('button', { name: '从父买入决策创建卖出决策' }).click()
  await expect(page.locator('.el-dialog:visible')).toContainText('不会自动确认或下单')
  await page.getByRole('button', { name: '取消', exact: true }).click()
  await expect(page.locator('.el-dialog:visible')).toHaveCount(0)

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
