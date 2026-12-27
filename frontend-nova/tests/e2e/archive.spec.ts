import { expect, test } from './fixtures'
import { login } from './support'

const closedId = 'QD-20261223225038781576'
const confirmedId = 'QD-20261223224905901357'

test('Archive OS 全量目录覆盖 32 项能力并保留待迁移工作台入口', async ({ page }) => {
  await login(page, '/archive')
  await expect(page.getByTestId('archive-rack')).toBeVisible()
  await page.getByTestId('open-archive-directory').click()
  await expect(page.getByTestId('archive-directory')).toBeVisible()
  await expect(page.locator('.directory-entry')).toHaveCount(34)
  await expect(page.getByTestId('archive-directory')).toContainText('32 项原有能力已登记')
  await page.getByTestId('archive-directory-search').fill('凭证工作台')
  await expect(page.locator('.directory-entry')).toHaveCount(1)
  await page.locator('.directory-entry').click()
  await expect(page).toHaveURL(/\/archive\/module\/accounting-vouchers$/)
  await expect(page.getByTestId('archive-module')).toContainText('目录已登记 / 等待业务域改造')
  await expect(page.getByRole('link', { name: '打开现有工作台' })).toHaveAttribute('href', 'http://localhost:5173/accounting/vouchers')
})

test('真实决策档案可键盘选择、阅读并进入 Decision 360', async ({ page }) => {
  await login(page, `/archive?decisionId=${closedId}`)
  await expect(page.getByTestId('archive-selected-id')).toHaveText(closedId)
  await expect(page.locator('.rack-column')).toHaveCount(5)
  await expect(page.locator('.rack-column').nth(3)).toContainText('13')
  await page.getByTestId('archive-rack').focus()
  await page.keyboard.press('ArrowRight')
  await expect(page.locator('.archive-selection__meta')).toContainText('ORDER')
  await expect(page.getByTestId('archive-selected-id')).toContainText('ORD-')
  await page.keyboard.press('Enter')
  await expect(page.getByTestId('archive-dossier')).toBeVisible()
  await expect(page.getByTestId('archive-dossier')).toContainText('orderId')
  await page.getByTestId('close-archive-dossier').click()
  await expect(page.getByTestId('archive-dossier')).toHaveCount(0)
  await page.getByRole('button', { name: `决策档案 ${closedId}` }).click()
  await expect(page.getByTestId('archive-selected-id')).toHaveText(closedId)
  await expect(page.locator('.archive-selection__meta')).toContainText('DECISION')
  await page.getByTestId('access-archive-file').click()
  await expect(page.getByTestId('archive-dossier')).toContainText('decisionItems')
  await page.getByTestId('open-archive-workbench').click()
  await expect(page).toHaveURL(new RegExp(`/quant/decisions/${closedId}$`))
  await expect(page.getByTestId('decision-360')).toBeVisible()
})

test('CONFIRMED 无委托档案保持空列并显示真实零关联', async ({ page }) => {
  await login(page, `/archive?decisionId=${confirmedId}`)
  await expect(page.getByTestId('archive-selected-id')).toHaveText(confirmedId)
  await expect(page.locator('.rack-column').nth(3)).toContainText('NO LINKED RECORDS')
  await expect(page.locator('.rack-column').nth(4)).toContainText('NO LINKED RECORDS')
  await page.getByTestId('access-archive-file').click()
  await expect(page.getByTestId('archive-dossier')).toContainText('decisionItems')
  await expect(page.getByTestId('archive-dossier')).toContainText('10')
  await expect(page.getByTestId('archive-dossier')).toContainText('reviewId')
})

test('Archive OS 1280×720 无横向溢出且支持 Reduced Motion', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await login(page, `/archive?decisionId=${closedId}`)
  await expect(page.getByTestId('archive-rack')).toBeVisible()
  const dimensions = await page.evaluate(() => ({ scroll: document.documentElement.scrollWidth, client: document.documentElement.clientWidth }))
  expect(dimensions.scroll).toBeLessThanOrEqual(dimensions.client + 1)
  const duration = await page.locator('.file-slab').first().evaluate((element) => getComputedStyle(element).transitionDuration)
  expect(['1e-05s', '0.00001s', '0s']).toContain(duration)
})

test('文档卡不遮挡右侧档案列且阅读器只有单层滚动', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 720 })
  await login(page, `/archive?decisionId=${closedId}`)
  await expect(page.getByTestId('access-archive-file')).toBeEnabled()
  for (const width of [1280, 1440]) {
    await page.setViewportSize({ width, height: width === 1280 ? 720 : 1000 })
    const overlaps = await page.evaluate(() => {
      const panel = document.querySelector('.archive-selection')!.getBoundingClientRect()
      return [...document.querySelectorAll('.rack-column')].map((column) => {
        const rect = column.getBoundingClientRect()
        return Math.max(0, Math.min(panel.right, rect.right) - Math.max(panel.left, rect.left)) * Math.max(0, Math.min(panel.bottom, rect.bottom) - Math.max(panel.top, rect.top))
      })
    })
    expect(overlaps.every((area) => area < 1)).toBe(true)
  }
  await page.setViewportSize({ width: 1280, height: 720 })
  await page.getByTestId('access-archive-file').click()
  await page.locator('.dossier-fields').hover()
  await page.mouse.wheel(0, 600)
  await expect.poll(() => page.locator('.dossier').evaluate((element) => element.scrollTop)).toBeGreaterThan(0)
  const metrics = await page.evaluate(() => ({
    fieldsClient: document.querySelector('.dossier-fields')!.clientHeight,
    fieldsScroll: document.querySelector('.dossier-fields')!.scrollHeight,
    fieldsTop: document.querySelector('.dossier-fields')!.scrollTop,
    bodyClient: document.documentElement.clientHeight,
    bodyScroll: document.documentElement.scrollHeight,
    windowTop: window.scrollY,
    topbarY: document.querySelector('.archive-topbar')!.getBoundingClientRect().y,
    dossierToplineY: document.querySelector('.dossier-topline')!.getBoundingClientRect().y,
  }))
  expect(metrics.fieldsClient).toBe(metrics.fieldsScroll)
  expect(metrics.fieldsTop).toBe(0)
  expect(metrics.bodyClient).toBe(metrics.bodyScroll)
  expect(metrics.windowTop).toBe(0)
  expect(metrics.topbarY).toBe(0)
  expect(Math.round(metrics.dossierToplineY)).toBe(86)
  await page.getByTestId('open-archive-directory').click()
  await expect(page.getByTestId('archive-directory')).toBeVisible()
  await page.getByRole('button', { name: '关闭目录' }).click()
  await expect(page.getByTestId('archive-dossier')).toBeVisible()
})
