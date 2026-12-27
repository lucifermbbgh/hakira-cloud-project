import { expect, test } from './fixtures'
import { login } from './support'

const closedId = 'QD-20261223225038781576'
const confirmedId = 'QD-20261223224905901357'

test('Archive OS 全量目录覆盖 32 项能力并统一使用模块路由', async ({ page }) => {
  await login(page, '/archive')
  await expect(page.getByTestId('archive-home')).toBeVisible()
  await page.getByTestId('open-archive-directory').click()
  await expect(page.getByTestId('archive-directory')).toBeVisible()
  await expect(page.locator('.directory-entry')).toHaveCount(34)
  await expect(page.getByTestId('archive-directory')).toContainText('32 项原有能力与 2 个工作入口')
  await page.getByTestId('archive-directory-search').fill('规则编辑器')
  await expect(page.locator('.directory-entry')).toHaveCount(1)
  await page.locator('.directory-entry').click()
  await expect(page).toHaveURL(/\/archive\/module\/quant-rules$/)
  await expect(page.getByTestId('archive-module')).toBeVisible()
  await expect(page.getByTestId('archive-module')).not.toContainText('QUEUED FOR ARCHIVE MIGRATION')
  await expect(page.getByTestId('archive-module')).not.toContainText('全量迁移排队')
  await expect(page.getByTestId('archive-module')).not.toContainText('MODULE NOT REGISTERED')
})

test('未知模块显示明确缺页并可返回今日工作', async ({ page }) => {
  await login(page, '/archive/module/not-a-real-module')
  await expect(page.getByTestId('archive-module')).toContainText('档案目录项不存在')
  await expect(page.getByTestId('archive-module')).toContainText('无法识别这个模块地址')
  await page.getByRole('link', { name: '返回今日工作' }).click()
  await expect(page).toHaveURL(/\/archive$/)
  await expect(page.getByTestId('archive-home')).toBeVisible()
})

test('今日工作以标的、规则、账户、金额和原因呈现真实任务，技术 ID 仅作次要信息', async ({ page }) => {
  await login(page, '/archive')
  await expect(page.getByTestId('archive-risk-list')).toBeVisible()
  await expect(page.getByTestId('archive-decision-list')).toBeVisible()
  await expect(page.getByRole('heading', { name: '数据健康摘要' })).toBeVisible()
  const titles = page.getByTestId('archive-card-title')
  await expect(titles.first()).toBeVisible()
  const titleTexts = await titles.allTextContents()
  expect(titleTexts.length).toBeGreaterThan(0)
  for (const title of titleTexts) {
    expect(title.trim()).not.toMatch(/^[A-Z]{2,12}-[A-Z0-9-]{8,}$/)
  }
  const decisionTitles = page.getByTestId('archive-decision-list').getByTestId('archive-card-title')
  await expect(decisionTitles.first()).toContainText('·')
  await expect(decisionTitles.first()).toContainText(/20\d{2}-\d{2}-\d{2}/)
  await expect(page.getByTestId('archive-decision-list').locator('.archive-technical-id code').first()).toContainText('QD-')
  await expect(page.getByTestId('archive-decision-list').getByRole('button', { name: '复制决策 ID' }).first()).toBeVisible()
  await expect(page.getByTestId('archive-rack')).toHaveCount(0)
})

test('旧 CLOSED 决策保留规则与买前档案，legacy 命中不冒充正式执行证据', async ({ page }) => {
  await login(page, `/archive/decisions?decisionId=${closedId}`)
  const evidence = page.getByTestId('decision-evidence')
  await expect(evidence).toBeVisible()
  await expect(evidence.locator('.evidence-timeline')).toBeVisible()
  await expect(evidence.locator('.decision-evidence__hero h2')).toContainText('· 2026-')
  await expect(evidence.locator('.decision-evidence__hero h2')).not.toContainText(closedId)
  const buyPlan = evidence.locator('.evidence-step').nth(2)
  await expect(buyPlan.locator('tbody tr')).toHaveCount(10)
  await expect(buyPlan.locator('tbody tr').first()).toContainText(/[一-龥]+（\d{6}）/)
  await expect(buyPlan.locator('tbody tr').first()).toContainText('买入')
  await expect(buyPlan.locator('tbody tr').first()).toContainText(/\d+ 股/)
  await expect(buyPlan.locator('tbody tr').first()).toContainText('¥')
  await expect(evidence.locator('.execution-record')).toHaveCount(0)
  await expect(page.getByTestId('empty-orders')).toContainText('decisionId')
  await expect(page.getByTestId('empty-fills')).toBeVisible()
  await expect(page.getByTestId('legacy-compat')).toContainText('13 笔')
  await expect(page.getByTestId('legacy-compat')).toContainText('不是决策关联依据')
  await expect(page.getByTestId('legacy-review-note')).toContainText('历史复盘')
  await expect(evidence.locator('.archive-technical-id code').filter({ hasText: closedId }).first()).toBeVisible()
  await page.getByTestId('open-decision-360').click()
  await expect(page).toHaveURL(new RegExp(`/quant/decisions/${closedId}$`))
  await expect(page.getByTestId('decision-360')).toBeVisible()
})

test('CONFIRMED 决策保留真实空委托与空成交，不伪造闭环证据', async ({ page }) => {
  await login(page, `/archive/decisions?decisionId=${confirmedId}`)
  const evidence = page.getByTestId('decision-evidence')
  await expect(evidence.locator('.evidence-timeline')).toBeVisible()
  await expect(page.getByTestId('empty-orders')).toContainText('decisionId')
  await expect(page.getByTestId('empty-fills')).toContainText('尚无关联成交')
  await expect(evidence.locator('.execution-record')).toHaveCount(0)
  await expect(evidence.locator('.evidence-step').nth(2)).toContainText('10 只标的')
})

test('Archive OS 1280×720 无横向溢出、Reduced Motion 生效且只有主容器纵向滚动', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await login(page, '/archive')
  await expect(page.getByTestId('archive-home')).toBeVisible()
  const dimensions = await page.evaluate(() => ({ scroll: document.documentElement.scrollWidth, client: document.documentElement.clientWidth }))
  expect(dimensions.scroll).toBeLessThanOrEqual(dimensions.client + 1)
  const duration = await page.getByTestId('archive-work-card').first().evaluate((element) => getComputedStyle(element).transitionDuration)
  expect(['1e-05s', '0.00001s', '0s']).toContain(duration)
  const scroller = page.locator('.archive-module-page')
  await scroller.evaluate((element) => { element.scrollTop = 600 })
  await expect.poll(() => scroller.evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  const metrics = await page.evaluate(() => ({
    bodyClient: document.documentElement.clientHeight,
    bodyScroll: document.documentElement.scrollHeight,
    windowTop: window.scrollY,
    topbarY: document.querySelector('.archive-topbar')!.getBoundingClientRect().y,
  }))
  expect(metrics.bodyClient).toBe(metrics.bodyScroll)
  expect(metrics.windowTop).toBe(0)
  expect(metrics.topbarY).toBe(0)
})

test('决策证据在 1280 与 1440 宽度下无遮挡，目录关闭后仍保留阅读位置', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 })
  await login(page, `/archive/decisions?decisionId=${closedId}`)
  await expect(page.getByTestId('decision-evidence').locator('.evidence-timeline')).toBeVisible()
  for (const width of [1280, 1440]) {
    await page.setViewportSize({ width, height: width === 1280 ? 720 : 1000 })
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)
    expect(overflow).toBeLessThanOrEqual(1)
    const columns = await page.locator('.decision-workspace').evaluate((element) => getComputedStyle(element).gridTemplateColumns)
    expect(columns).not.toBe('none')
  }
  await page.setViewportSize({ width: 1280, height: 720 })
  const scroller = page.locator('.archive-module-page')
  await scroller.evaluate((element) => { element.scrollTop = 700 })
  await expect.poll(() => scroller.evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  await page.getByTestId('open-archive-directory').click()
  await expect(page.getByTestId('archive-directory')).toBeVisible()
  await page.getByRole('button', { name: '关闭目录' }).click()
  await expect(page.getByTestId('decision-evidence')).toBeVisible()
  expect(await scroller.evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  expect(await page.evaluate(() => window.scrollY)).toBe(0)
})
