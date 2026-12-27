import { mkdir, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Page } from '@playwright/test'

import { expect, test } from './fixtures'
import { login } from './support'

const outputDir = path.resolve('test-results/comparison')
const closedId = 'QD-20261223225038781576'

async function loginMain(page: Page, target: string): Promise<void> {
  await page.goto(`http://localhost:5173/login?redirect=${encodeURIComponent(target)}`)
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await page.waitForURL((url) => url.origin === 'http://localhost:5173' && (url.pathname === target || (target === '/quant/research' && url.pathname.startsWith('/quant/research'))), { timeout: 30_000 })
  await page.waitForLoadState('networkidle')
}

async function capture(page: Page, name: string, fullPage = false): Promise<void> {
  await mkdir(outputDir, { recursive: true })
  await page.screenshot({ path: path.join(outputDir, name), fullPage, animations: 'disabled' })
}

test('5173 5174 同数据量化研究对比截图', async ({ page, browser }) => {
  test.setTimeout(180_000)
  const mainContext = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
  const mainPage = await mainContext.newPage()
  const errors: string[] = []
  const writes: string[] = []
  mainPage.on('pageerror', (error) => errors.push(error.message))
  mainPage.on('request', (request) => {
    const url = new URL(request.url())
    if (url.port === '9000' && url.pathname !== '/login' && request.method() !== 'GET') writes.push(`${request.method()} ${url.pathname}`)
  })

  await login(page, '/quant/research/catalog')
  await expect(page.getByTestId('metric-values')).toBeVisible()
  await capture(page, 'nova-catalog-1440.png')
  await loginMain(mainPage, '/quant/research')
  await expect(mainPage.getByRole('heading', { name: '量化研究工作台' })).toBeVisible()
  await mainPage.locator('.el-table__body-wrapper tbody tr').filter({ hasText: '000411' }).first().click()
  await expect(mainPage.locator('.quant-catalog-bottom .el-table').nth(1).locator('tbody tr')).toHaveCount(9)
  await expect(mainPage.getByText('登录成功', { exact: true })).toBeHidden()
  await capture(mainPage, 'main-catalog-1440.png')

  await page.goto('/quant/research/runs?ruleId=QR-MED-SCORE-V1')
  await expect(page.getByTestId('run-detail')).toBeVisible()
  const runId = (await page.getByTestId('selected-run-id').textContent())?.trim() ?? ''
  await capture(page, 'nova-run-1440.png')
  await mainPage.goto('http://localhost:5173/quant/research/runs')
  await expect(mainPage.locator('.quant-run-grid')).toBeVisible({ timeout: 10_000 })
  await capture(mainPage, 'main-run-1440.png')
  await expect(mainPage.locator('body')).toContainText(runId, { timeout: 10_000 })

  await writeFile(path.join(outputDir, 'research-metadata.json'), JSON.stringify({ capturedAt: new Date().toISOString(), runId, viewport: { width: 1440, height: 1000 }, gateway: 'http://localhost:9000' }, null, 2))
  expect(errors).toEqual([])
  expect(writes).toEqual([])
  await mainContext.close()
})

test('同数据决策对比与 NOVA 主题响应式截图', async ({ page, browser }) => {
  test.setTimeout(180_000)
  const mainContext = await browser.newContext({ viewport: { width: 1440, height: 1000 } })
  const mainPage = await mainContext.newPage()
  const errors: string[] = []
  mainPage.on('pageerror', (error) => errors.push(error.message))

  await login(page, `/quant/decisions/${closedId}`)
  await expect(page.getByTestId('evidence-chain')).toContainText('13 笔关联委托')
  await capture(page, 'nova-decision360-1440.png', true)
  await loginMain(mainPage, '/quant/research')
  await mainPage.goto('http://localhost:5173/quant/research/decisions')
  await expect(mainPage.locator('.decision-list-card')).toBeVisible({ timeout: 10_000 })
  await mainPage.getByText(closedId, { exact: true }).first().click()
  await expect(mainPage.locator('.decision-detail-card')).toContainText(closedId)
  await capture(mainPage, 'main-decision-1440.png', true)

  await page.goto('/today')
  await expect(page.getByTestId('risk-list')).toBeVisible()
  await capture(page, 'nova-today-dark-1440.png', true)
  await page.getByTestId('theme-toggle').click()
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  await capture(page, 'nova-today-light-1440.png')
  await page.getByTestId('theme-toggle').click()
  await page.setViewportSize({ width: 1280, height: 720 })
  await capture(page, 'nova-today-dark-1280.png')

  await mainPage.goto('http://localhost:5173/trade/portfolios')
  await mainPage.waitForLoadState('networkidle')
  await expect(mainPage.getByRole('heading', { name: '组合与风控' })).toBeVisible()
  await capture(mainPage, 'main-risk-source-1440.png', true)
  await writeFile(path.join(outputDir, 'decision-metadata.json'), JSON.stringify({ capturedAt: new Date().toISOString(), decisionId: closedId, viewports: [{ width: 1440, height: 1000 }, { width: 1280, height: 720 }] }, null, 2))
  expect(errors).toEqual([])
  await mainContext.close()
})
