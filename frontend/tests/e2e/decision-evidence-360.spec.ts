import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

import { openQuantMenu } from './navigation'

async function readApi(page: Page, path: string): Promise<Record<string, any>> {
  const token = await page.evaluate(() => localStorage.getItem('hakira-ledger.token'))
  return page.evaluate(async ({ path, token }) => {
    const response = await fetch(`http://localhost:9000${path}`, { headers: { Authorization: `Bearer ${token}` } })
    return response.json()
  }, { path, token })
}

async function waitForApi(page: Page, path: string, action: () => Promise<unknown>): Promise<Response> {
  const pending = page.waitForResponse((response) => {
    const url = new URL(response.url())
    return url.origin === 'http://localhost:9000' && url.pathname === path && response.request().method() !== 'OPTIONS'
  })
  await action()
  const response = await pending
  expect(response.status()).toBe(200)
  if (path === '/login') {
    const body = await response.json()
    expect(body.resultCode ?? body.code).toBe(0)
  } else {
    const body = await readApi(page, path)
    expect(body.resultCode ?? body.code).toBe(0)
  }
  return response
}

test('Decision 360 区分未确认、无关联委托和历史只读证据', async ({ page }) => {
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
  await openQuantMenu(page)
  await waitForApi(page, '/quant/decisions/page', () => page.getByRole('menuitem', { name: '决策与复盘', exact: true }).click())
  const largePage = page.waitForResponse((response) => new URL(response.url()).pathname === '/quant/decisions/page' && new URL(response.url()).searchParams.get('size') === '100')
  await page.locator('.decision-list-card .el-pagination .el-select').click()
  await page.getByRole('option', { name: '100条/页' }).click()
  expect((await largePage).status()).toBe(200)

  const panel = page.locator('[data-testid="decision-evidence-360"]')
  await expect(panel).toHaveCount(0)
  const draftList = await readApi(page, '/quant/decisions/page?page=1&size=100')
  const draft = draftList.data.items.find((item: any) => item.status === 'DRAFT')
  expect(draft).toBeTruthy()
  const draftId = draft.decisionId
  await waitForApi(page, `/quant/decisions/${draftId}/360`, () => page.locator('.decision-list-card tbody tr').filter({ hasText: draftId }).click())
  await expect(panel).toBeVisible()
  const draftBody = await readApi(page, `/quant/decisions/${draftId}/360`)
  expect(draftBody.data.precheck.primaryBlocker).toBe('NOT_CONFIRMED')
  await expect(panel).toContainText('决策尚未确认')
  await expect(panel).toContainText('先确认决策')
  await expect(panel).toContainText('未关联')
  await expect(panel).toContainText(draftBody.data.formalEligible ? '正式前瞻样本' : '非正式 / 仅研究')

  const confirmedId = 'QD-20261223224905901357'
  await page.keyboard.press('Escape')
  await waitForApi(page, `/quant/decisions/${confirmedId}/360`, () => page.locator('.decision-list-card tbody tr').filter({ hasText: confirmedId }).click())
  const confirmedBody = await readApi(page, `/quant/decisions/${confirmedId}/360`)
  expect(confirmedBody.data.precheck.primaryBlocker).toBe('NO_LINKED_ORDERS')
  await expect(panel).toContainText('尚未关联任何委托')
  await expect(panel).toContainText('新建决策或带 reason 取消本决策')
  await expect(panel).toContainText('证据未就绪')

  const ruleDecisionId = 'QD-20261228230511446896'
  await page.keyboard.press('Escape')
  await waitForApi(page, `/quant/decisions/${ruleDecisionId}/360`, () => page.locator('.decision-list-card tbody tr').filter({ hasText: ruleDecisionId }).click())
  const ruleBody = await readApi(page, `/quant/decisions/${ruleDecisionId}/360`)
  const ruleSnapshot = ruleBody.data.decisionDoc.snapshot
  expect(ruleBody.data.decision.source).toBe('RULE')
  expect(ruleSnapshot.factorTrace.length).toBeGreaterThan(0)
  const primaryBlocker = ruleBody.data.precheck.blockers.find((item: any) => item.code === ruleBody.data.precheck.primaryBlocker)
  await expect(panel).toContainText('RULE')
  if (primaryBlocker) {
    await expect(panel).toContainText(primaryBlocker.message)
    await expect(panel).toContainText(primaryBlocker.nextStep)
  } else {
    expect(ruleBody.data.precheck.state).toBe('REVIEWED')
    expect(ruleBody.data.precheck.blockers).toHaveLength(0)
    await expect(panel).toContainText('已复盘')
    const reviewAuditWarning = ruleBody.data.precheck.warnings.find((item: any) => item.code === 'NO_REVIEW_AUDIT')
    if (reviewAuditWarning) await expect(panel).toContainText(reviewAuditWarning.message)
  }
  await expect(panel).toContainText('BACKFILL 历史回补')
  await expect(panel).toContainText(ruleSnapshot.rule.ruleId)
  await panel.getByRole('tab', { name: /指标与评分证据/ }).click()
  const factor = ruleSnapshot.factorTrace.find((item: any) => item.selected)
  await expect(panel).toContainText(`${factor.code} ${factor.name}`)
  await expect(panel).toContainText(factor.items[0].contributionPoints.toFixed(4))
  await expect(panel).toContainText('只解释 SCORE 评分')
  await page.screenshot({ path: 'test-results/decision-evidence-360-factors.png', fullPage: true })
  await panel.getByRole('tab', { name: /候选与排除原因/ }).click()
  const blocked = ruleSnapshot.candidates.filter((item: any) => item.selected && !item.orderable)
  expect(blocked.length).toBeGreaterThan(0)
  const candidatePanel = page.getByTestId('decision-candidate-evidence')
  await expect(candidatePanel).toBeVisible()
  for (const candidate of blocked) {
    await expect(candidatePanel).toContainText(candidate.code)
  }
  await expect(candidatePanel).toContainText(`一手 ${ruleSnapshot.constraints.lotSize} 股金额`)
  await expect(candidatePanel).toContainText('目标金额 9,500.00 元，预算不足，不可下单')
  await page.screenshot({ path: 'test-results/decision-evidence-360.png', fullPage: true })

  const firstBlocked = blocked[0]
  const firstCalculation = ruleSnapshot.calculation.find((item: any) => item.code === firstBlocked.code)
  const oneLotAmount = new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 }).format(firstCalculation.referencePrice * firstCalculation.inputs.lotSize)
  await page.getByTestId(`candidate-evaluation-${firstBlocked.code}`).click()
  const evaluation = page.getByTestId('candidate-rule-evaluation')
  await expect(evaluation).toBeVisible()
  await expect(evaluation).toContainText(ruleSnapshot.rule.ruleName)
  await expect(evaluation).toContainText(`评分 ${firstBlocked.score.toFixed(2)}/100，排名第 ${firstBlocked.rankNo}`)
  await expect(evaluation).toContainText(`一手 ${firstCalculation.inputs.lotSize} 股金额 ${oneLotAmount} 元 > 目标金额 9,500.00 元，预算不足，不可下单`)
  await expect(evaluation).toContainText('多规则综合/否决数据尚未提供')
  await expect(evaluation.locator('.candidate-evaluation-card')).toHaveCount(2)
  await page.screenshot({ path: 'test-results/decision-candidate-evaluation.png', fullPage: false })
  await page.locator('.el-drawer__close-btn').last().click()
  await expect(evaluation).toBeHidden()
  await panel.getByRole('tab', { name: /数量计算与约束/ }).click()
  await expect(panel).toContainText(ruleSnapshot.calculation[0].formula)
  await expect(panel).toContainText(ruleSnapshot.calculation[0].rounding)

  const closedId = 'QD-20261223225038781576'
  await page.keyboard.press('Escape')
  await waitForApi(page, `/quant/decisions/${closedId}/360`, () => page.locator('.decision-list-card tbody tr').filter({ hasText: closedId }).click())
  const closedBody = await readApi(page, `/quant/decisions/${closedId}/360`)
  expect(closedBody.data.precheck.state).toBe('LEGACY_READ_ONLY')
  expect(closedBody.data.legacyCompat.strategyMatchedOrderCount).toBeGreaterThan(0)
  await expect(panel).toContainText('历史 legacy 数据')
  await expect(panel).toContainText('历史只读')
  await expect(panel).toContainText(`历史 strategy 命中 ${closedBody.data.legacyCompat.strategyMatchedOrderCount} 笔`)
  await expect(panel).toContainText('不计入显式执行证据')
  await expect(page.getByRole('button', { name: '生成复盘', exact: true })).toHaveCount(0)
  await page.screenshot({ path: 'test-results/decision-evidence-360-legacy.png', fullPage: true })

  let notClosed: { id: string; message: string } | undefined
  for (const item of draftList.data.items) {
    const candidate = (await readApi(page, `/quant/decisions/${item.decisionId}`)).data
    if (candidate.reviewPrecheck?.primaryBlocker === 'NOT_CLOSED') {
      const blocker = candidate.reviewPrecheck.blockers.find((entry: any) => entry.code === 'NOT_CLOSED')
      notClosed = { id: item.decisionId, message: blocker.message }
      break
    }
  }
  expect(notClosed).toBeTruthy()
  if (!notClosed) throw new Error('未找到真实 NOT_CLOSED 决策')
  await page.keyboard.press('Escape')
  await waitForApi(page, `/quant/decisions/${notClosed.id}/360`, () => page.locator('.decision-list-card tbody tr').filter({ hasText: notClosed.id }).click())
  await expect(panel).toContainText(notClosed.message)
  const decisionDetail = page.locator('.decision-detail-card')
  await decisionDetail.getByRole('tab', { name: '复盘报告', exact: true }).click()
  await expect(decisionDetail.getByTestId('review-action-hint')).toHaveText(notClosed.message)
  await expect(decisionDetail.getByRole('button', { name: '生成复盘', exact: true })).toBeDisabled()
  await page.screenshot({ path: 'test-results/decision-not-closed.png', fullPage: true })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
