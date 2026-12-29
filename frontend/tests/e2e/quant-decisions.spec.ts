import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

import { openQuantMenu } from './navigation'

function money(value: unknown): string {
  return new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(Number(value))
}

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

test('量化决策、买前报告、T+1 预览与复盘只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/quant/research')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await waitForApi(page, '/quant/rules', () => page.goto('/quant/research'))
  await expect(page.getByRole('heading', { name: '量化研究工作台' })).toBeVisible()
  await openQuantMenu(page)
  const statsPending = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/decisions/stats')
  const decisionsBody = await waitForApi(page, '/quant/decisions/page', () => page.getByRole('menuitem', { name: '决策与复盘', exact: true }).click())

  const list = page.locator('.decision-list-card')
  const detail = page.locator('.decision-detail-card')
  await expect(detail).toHaveCount(0)
  await expect(list.locator('.el-table__body tbody tr')).toHaveCount(decisionsBody.data.items.length)
  await expect(page.locator('.decision-stats-grid .metric-card')).toHaveCount(8)
  const statsBody = await (await statsPending).json()
  expect(statsBody.data.decisions).toBe(decisionsBody.data.total)
  await expect(page.locator('.decision-stats-grid .metric-card').filter({ hasText: '决策总数 / 其中已复盘' })).toContainText(`${statsBody.data.decisions} / ${statsBody.data.reviewed}`)
  await expect(page.locator('.decision-stats-grid .metric-card').filter({ hasText: '复盘样本累计净盈亏' })).toContainText(money(statsBody.data.cumulativeNetPnl))
  await expect(page.locator('.decision-stats-grid .metric-card').filter({ hasText: '复盘样本累计费用' })).toContainText(money(statsBody.data.cumulativeFees))
  await expect(page.getByTestId('review-sample-stats')).toContainText('仅统计已有 review 的样本')
  await expect(page.getByTestId('account-realized-pnl')).toContainText('账户已实现盈亏')
  const largePage = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/decisions/page' && new URL(response.url()).searchParams.get('size') === '100')
  await list.locator('.el-pagination .el-select').click()
  await page.getByRole('option', { name: '100条/页' }).click()
  expect((await largePage).status()).toBe(200)
  await waitForApi(page, '/quant/decisions/QD-20261223225038781576', () => list.locator('.el-table__body tbody tr').filter({ hasText: 'QD-20261223225038781576' }).click())
  await expect(detail).toContainText('QD-20261223225038781576')
  await expect(detail).toContainText('SIM-QTEST-01')
  await expect(detail.getByRole('tabpanel', { name: '买前决策报告' }).locator('.el-table__body tbody tr')).toHaveCount(10)

  await detail.getByRole('tab', { name: '复盘报告', exact: true }).click()
  const reviewPanel = detail.getByRole('tabpanel', { name: '复盘报告' })
  await expect(reviewPanel).toContainText('53,123.00')
  await expect(reviewPanel).toContainText('53,285.00')
  await expect(reviewPanel).toContainText('74.30')
  await expect(reviewPanel).toContainText('0.14%')
  await expect(reviewPanel).toContainText('1.00%')
  await expect(reviewPanel.locator('.el-table__body tbody tr')).toHaveCount(6)
  await page.screenshot({ path: 'test-results/quant-decisions.png' })

  await page.keyboard.press('Escape')
  await waitForApi(page, '/quant/decisions/QD-20261223224905901357', () => list.locator('.el-table__body tbody tr').filter({ hasText: 'QD-20261223224905901357' }).click())
  await expect(detail).toContainText('SIM-001')
  await expect(detail).toContainText('已确认')
  await detail.getByRole('tab', { name: 'T+1 预览', exact: true }).click()
  const previewPanel = detail.getByRole('tabpanel', { name: 'T+1 预览' })
  await expect(previewPanel.getByLabel('预览交易日')).toHaveValue('2026-12-23')
  await waitForApi(page, '/quant/decisions/QD-20261223224905901357/preview', () => previewPanel.getByRole('button', { name: '生成只读预览' }).click())
  await expect(previewPanel.locator('.el-descriptions__label').filter({ hasText: '开盘止损' }).locator('+ td')).toHaveText('0')
  await expect(previewPanel.locator('.el-descriptions__label').filter({ hasText: '盘中止损' }).locator('+ td')).toHaveText('0')
  await expect(previewPanel.locator('.el-descriptions__label').filter({ hasText: '止盈' }).locator('+ td')).toHaveText('3')
  await expect(previewPanel.locator('.el-table__body tbody tr')).toHaveCount(10)

  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: '去选择规则运行', exact: true }).click()
  await expect(page).toHaveURL(/\/quant\/research\/runs/)
  await page.getByRole('button', { name: '用当前批次创建 BUY 草案', exact: true }).click()
  const createDialog = page.getByRole('dialog', { name: '从已选运行批次创建 BUY 草案' })
  await expect(createDialog).toBeVisible()
  await expect(createDialog).toContainText('来源规则')
  await expect(createDialog).toContainText('来源 runId')
  await expect(createDialog).toContainText('BACKFILL 历史回补')
  await expect(createDialog).toContainText('不会自动确认、关联委托或下单')
  await expect(createDialog).toContainText('退出策略（中文模板）')
  await expect(createDialog).toContainText('费后止盈（%）')
  await expect(createDialog).toContainText('T+1 开盘缺口或盘中触发')
  await expect(createDialog.getByLabel('Run ID', { exact: true })).toHaveCount(0)
  await expect(createDialog.getByLabel('退出策略 JSON', { exact: true })).toHaveCount(0)
  await page.screenshot({ path: 'test-results/run-decision-create.png', fullPage: true })
  await createDialog.getByRole('button', { name: '取消', exact: true }).click()
  await expect(createDialog).toBeHidden()

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
