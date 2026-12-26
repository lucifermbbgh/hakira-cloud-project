import { expect, test } from '@playwright/test'

test('侧边栏排他展开、独立滚动与子菜单风格一致', async ({ page }) => {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  await page.setViewportSize({ width: 1440, height: 520 })
  await page.goto('/login')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/\/dashboard/)

  await page.getByText('交易管理', { exact: true }).click()
  await expect(page.getByText('持仓与估值', { exact: true })).toBeVisible()
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)

  await page.getByText('会计核算', { exact: true }).click()
  await expect(page.getByText('凭证工作台', { exact: true })).toBeVisible()
  await expect(page.getByText('持仓与估值', { exact: true })).toBeHidden()
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)
  await expect(page.locator('.app-menu .el-sub-menu .el-menu .el-menu-item .el-icon')).toHaveCount(0)

  await page.getByText('实时运营', { exact: true }).click()
  await expect(page.getByRole('menuitem', { name: '数据底座', exact: true })).toBeVisible()
  await expect(page.getByText('凭证工作台', { exact: true })).toBeHidden()
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)
  await page.getByRole('menuitem', { name: '数据底座', exact: true }).click()
  await expect(page).toHaveURL(/\/realtime\/bigdata/)

  await page.getByText('量化研究', { exact: true }).click()
  await expect(page.getByRole('menuitem', { name: '行业与指标目录', exact: true })).toBeVisible()
  await expect(page.getByText('凭证工作台', { exact: true })).toBeHidden()
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)
  await page.getByRole('menuitem', { name: '运行结果看板', exact: true }).click()
  await expect(page).toHaveURL(/\/quant\/research\/runs/)
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)

  const menu = page.locator('.app-menu')
  const dimensions = await menu.evaluate((element) => ({ scrollHeight: element.scrollHeight, clientHeight: element.clientHeight }))
  expect(dimensions.scrollHeight).toBeGreaterThan(dimensions.clientHeight)
  await menu.evaluate((element) => { element.scrollTop = element.scrollHeight })
  const systemMenu = page.getByText('系统管理', { exact: true })
  await expect(systemMenu).toBeInViewport()
  await expect(page.locator('.app-sidebar__footer')).toBeVisible()

  await systemMenu.click()
  await expect(page.getByText('基础字典', { exact: true })).toBeVisible()
  await expect(page.getByRole('menuitem', { name: '行业与指标目录', exact: true })).toBeHidden()
  await expect(page.getByText('凭证工作台', { exact: true })).toBeHidden()
  await expect(page.locator('.app-menu > .el-sub-menu.is-opened')).toHaveCount(1)
  await page.screenshot({ path: 'test-results/sidebar-navigation.png', fullPage: true })
  expect(errors).toEqual([])
})
