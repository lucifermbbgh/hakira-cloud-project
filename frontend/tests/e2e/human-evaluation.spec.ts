import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}

test('PHASE3-13～16 事前事中事后人类视图使用真实中文响应并保持只读', async ({ page }) => {
  test.setTimeout(180_000)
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
  await expect(page.locator('.decision-list-card .el-table__body tbody tr').first()).toBeVisible()
  const largePage = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/decisions/page' && new URL(response.url()).searchParams.get('size') === '100')
  await page.locator('.decision-list-card .el-pagination .el-select').click()
  await page.getByRole('option', { name: '100条/页' }).click()
  expect((await largePage).status()).toBe(200)

  const decisionId = 'QD-20261229220213906131'
  const briefPending = page.waitForResponse((response) => new URL(response.url()).pathname === `/quant/human/decisions/${decisionId}/brief`)
  await page.locator(`[data-decision-id="${decisionId}"]`).click()
  expect((await briefPending).status()).toBe(200)
  const briefBody = (await readApi(page, `/quant/human/decisions/${decisionId}/brief?focusCode=600285`)).data
  const detail = page.locator('.decision-detail-card')
  const brief = page.getByTestId('decision-human-brief')
  await expect(brief).toBeVisible()
  await expect(brief).toContainText(briefBody.conclusionText)
  await expect(brief).toContainText(briefBody.feedbackUse.stateText)
  await expect(brief).toContainText(briefBody.feedbackUse.reason)
  const focus = brief.locator('.el-select')
  await focus.click()
  const focusPending = page.waitForResponse((response) => new URL(response.url()).pathname === `/quant/human/decisions/${decisionId}/brief` && new URL(response.url()).searchParams.get('focusCode') === '600285')
  await page.getByRole('option', { name: '羚锐制药', exact: true }).click()
  expect((await focusPending).status()).toBe(200)
  await expect(brief).toContainText('羚锐制药')
  for (const reason of briefBody.reasons) await expect(brief).toContainText(reason.text)
  const defaultBriefText = await brief.innerText()
  expect(defaultBriefText).not.toContain(decisionId)
  expect(defaultBriefText).not.toContain('OBSERVED_ONLY')
  expect(defaultBriefText).not.toContain('QR-MED-SCORE-V1')
  await page.screenshot({ path: 'test-results/human-pre-trade-brief.png', fullPage: false, animations: 'disabled' })

  await detail.getByRole('tab', { name: '技术证据', exact: true }).click()
  const evidence = page.getByTestId('decision-evidence-360')
  await expect(evidence).toBeVisible()
  const decision360 = (await readApi(page, `/quant/decisions/${decisionId}/360`)).data
  await expect(page.getByTestId('decision-360-feedback-use')).toContainText(decision360.feedbackUse.stateText)
  await expect(page.getByTestId('decision-360-feedback-use')).toContainText(decision360.feedbackUse.reason)
  await page.keyboard.press('Escape')

  const inFlightPath = '/quant/human/in-flight?accountId=SIM-QTEST-01&asOfDate=2026-12-29&page=1&size=10'
  const inFlightPending = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/human/in-flight' && new URL(response.url()).searchParams.get('asOfDate') === '2026-12-29')
  await page.goto('/quant/research/in-flight?accountId=SIM-QTEST-01&asOfDate=2026-12-29')
  expect((await inFlightPending).status()).toBe(200)
  const inFlightBody = (await readApi(page, inFlightPath)).data
  const inFlight = page.getByTestId('human-inflight-workspace')
  await expect(inFlight).toBeVisible()
  await expect(inFlight).toContainText(inFlightBody.conclusionText)
  await expect(inFlight.locator('.inflight-group')).toHaveCount(inFlightBody.items.length)
  await expect(inFlight).toContainText('开盘处置快照')
  const inFlightText = await inFlight.innerText()
  expect(inFlightText).not.toContain('QD-')
  expect(inFlightText).not.toContain('EXD-')
  await page.screenshot({ path: 'test-results/human-inflight-list.png', fullPage: true })

  const parentId = inFlightBody.items[0].technicalDetails.parentDecisionId
  const inFlightDetailPending = page.waitForResponse((response) => new URL(response.url()).pathname === `/quant/human/in-flight/${parentId}`)
  await inFlight.locator('.inflight-group').first().getByRole('button', { name: '查看逐股处置' }).click()
  expect((await inFlightDetailPending).status()).toBe(200)
  const inFlightDetailBody = (await readApi(page, `/quant/human/in-flight/${parentId}?accountId=SIM-QTEST-01&asOfDate=2026-12-29`)).data
  const inFlightDrawer = page.getByTestId('inflight-detail-drawer')
  await expect(inFlightDrawer).toBeVisible()
  await expect(inFlightDrawer.locator('.el-table__body tbody tr')).toHaveCount(inFlightDetailBody.items.length)
  await expect(inFlightDrawer).toContainText(inFlightDetailBody.items[0].holdingText)
  await expect(inFlightDrawer).toContainText(inFlightDetailBody.items[0].reasonText)
  await expect(inFlightDrawer).toContainText(inFlightDetailBody.items[0].resultText)
  const inFlightDetailText = await inFlightDrawer.innerText()
  expect(inFlightDetailText).not.toContain('UNFILLED_')
  expect(inFlightDetailText).not.toContain('SIMULATED_')
  await inFlightDrawer.locator('.el-table__expand-icon').first().click()
  await expect(inFlightDrawer.locator('.inflight-evidence')).toContainText('为什么这样判断')
  await page.screenshot({ path: 'test-results/human-inflight-detail.png', fullPage: false, animations: 'disabled' })
  await inFlightDrawer.locator('.el-drawer__close-btn').click()

  const filter = inFlight.locator('.filter-card')
  const dateInput = filter.locator('.el-form-item').filter({ hasText: '处置交易日' }).locator('input')
  await dateInput.fill('2026-12-18')
  await dateInput.press('Enter')
  const historyPending = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/human/in-flight' && new URL(response.url()).searchParams.get('asOfDate') === '2026-12-18' && new URL(response.url()).searchParams.get('page') === '1')
  await filter.getByRole('button', { name: '查询处置' }).click()
  expect((await historyPending).status()).toBe(200)
  const historyFirst = (await readApi(page, '/quant/human/in-flight?accountId=SIM-QTEST-01&asOfDate=2026-12-18&page=1&size=10')).data
  expect(historyFirst.totalPages).toBeGreaterThan(1)
  const historySecondPending = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/human/in-flight' && new URL(response.url()).searchParams.get('page') === '2')
  await inFlight.locator('.el-pager li').filter({ hasText: /^2$/ }).click()
  expect((await historySecondPending).status()).toBe(200)
  const historySecond = (await readApi(page, '/quant/human/in-flight?accountId=SIM-QTEST-01&asOfDate=2026-12-18&page=2&size=10')).data
  await expect(inFlight.locator('.inflight-group')).toHaveCount(historySecond.items.length)

  const postPath = '/quant/human/post-trade?accountId=SIM-QTEST-01&fromDate=2026-12-01&toDate=2026-12-29'
  const postPending = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/human/post-trade')
  await page.goto('/quant/research/post-trade?accountId=SIM-QTEST-01&fromDate=2026-12-01&toDate=2026-12-29')
  expect((await postPending).status()).toBe(200)
  const postBody = (await readApi(page, postPath)).data
  const post = page.getByTestId('human-posttrade-workspace')
  await expect(post).toBeVisible()
  await expect(post.locator('.posttrade-card')).toHaveCount(4)
  await expect(post).toContainText(postBody.headline)
  await expect(page.getByTestId('posttrade-experience-card')).toContainText('不用于下一笔买入')
  for (const metric of postBody.performance.primaryMetrics) await expect(page.getByTestId('posttrade-performance-card')).toContainText(metric.value)
  const postText = await post.innerText()
  for (const raw of ['EVAL_STD_V2', 'INSUFFICIENT', 'INTRADAY_BF', 'NO_FORWARD_WINDOW', 'allocation', 'SHADOW ONLY', 'QD-', 'EXD-', 'QR-']) expect(postText).not.toContain(raw)
  expect(postText).not.toContain('组合评价 v2')
  await page.screenshot({ path: 'test-results/human-posttrade-four-questions.png', fullPage: true })

  await page.getByRole('button', { name: '看懂这段时间的表现' }).click()
  const performanceDrawer = page.getByTestId('posttrade-detail-drawer')
  await expect(performanceDrawer).toBeVisible()
  await expect(performanceDrawer.locator('.el-table__body tbody tr')).toHaveCount(postBody.performance.metrics.length)
  await expect(performanceDrawer).toContainText(postBody.performance.dataQualityText)
  await expect(performanceDrawer.locator('pre')).toBeHidden()
  await page.screenshot({ path: 'test-results/human-posttrade-performance.png', fullPage: false, animations: 'disabled' })
  await performanceDrawer.locator('.el-drawer__close-btn').click()

  await page.getByRole('button', { name: '看执行是否合格' }).click()
  await expect(performanceDrawer).toBeVisible()
  for (const policy of postBody.execution.policySummaries) {
    await expect(performanceDrawer).toContainText(policy.label)
    await expect(performanceDrawer).toContainText(policy.slippageText)
  }
  await expect(performanceDrawer).toContainText('无法判断（没有独立成交基准）')
  await page.screenshot({ path: 'test-results/human-posttrade-execution.png', fullPage: false, animations: 'disabled' })
  await performanceDrawer.locator('.el-drawer__close-btn').click()

  await page.getByRole('button', { name: '看经验证据' }).click()
  await expect(performanceDrawer).toContainText('当前经验只作研究观察，不用于下一笔买入')
  for (const item of postBody.experience.details) {
    await expect(performanceDrawer).toContainText(item.label)
    await expect(performanceDrawer).toContainText(item.coverageText)
  }
  await page.screenshot({ path: 'test-results/human-posttrade-experience.png', fullPage: false, animations: 'disabled' })
  await performanceDrawer.locator('.el-drawer__close-btn').click()

  await page.goto('/quant/research/feedback')
  await expect(page).toHaveURL(/\/quant\/research\/post-trade/)
  await expect(page.getByTestId('human-posttrade-workspace')).toBeVisible()

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
