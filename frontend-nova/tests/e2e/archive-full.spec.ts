import { expect, test } from './fixtures'
import { login } from './support'

const modules = [
  ['trade-dashboard', '交易驾驶舱'],
  ['trade-positions', '持仓与估值'],
  ['trade-reconcile', '每日对账'],
  ['trade-fills', '成交记录'],
  ['trade-orders', '委托与执行管理'],
  ['trade-market', '行情研究'],
  ['trade-strategies', '策略运行结果'],
  ['trade-strategy-detail', '策略运行详情'],
  ['trade-portfolios', '组合与风控'],
  ['trade-operations', '交易运营'],
  ['audit-dashboard', '审计看板'],
  ['audit-findings', '异常命中'],
  ['audit-rules', '审计规则目录'],
  ['audit-runs', '审计跑批历史'],
  ['audit-logs', '操作审计日志'],
  ['audit-trace', '凭证全链路追溯'],
  ['audit-chain', '链上存证与校验'],
  ['accounting-vouchers', '凭证工作台'],
  ['accounting-voucher-detail', '凭证详情'],
  ['accounting-ledger', '账簿中心'],
  ['accounting-reports', '报表中心'],
  ['accounting-delivery', '模板覆盖与导出记录'],
  ['accounting-budget', '预算执行'],
  ['accounting-reconciliation', '批处理对账'],
  ['realtime-bigdata', '数据底座运行状态'],
  ['quant-catalog', '行业与指标目录'],
  ['quant-rules', '规则编辑器'],
  ['quant-runs', '运行结果看板'],
  ['quant-decisions', '决策与复盘'],
  ['system-users', '用户与角色'],
  ['system-roles', '角色与权限'],
  ['system-dictionaries', '基础字典'],
] as const

for (const [moduleId, title] of modules) {
  test(`全量 Archive 模块 / ${title}`, async ({ page }) => {
    await login(page, `/archive/module/${moduleId}`)
    await expect(page.locator(`[data-testid="archive-domain-module"][data-module-id="${moduleId}"]`)).toBeVisible({ timeout: 30_000 })
    await expect(page.locator('h1').first()).toBeVisible()
    await expect(page.locator('body')).not.toContainText('QUEUED FOR ARCHIVE MIGRATION')
    await expect(page.locator('body')).not.toContainText('档案目录项不存在')
    await page.waitForLoadState('networkidle')
  })
}

test('共享业务组件在连续目录导航时重新加载对应模块', async ({ page }) => {
  await login(page, '/archive/module/trade-orders')
  await expect(page.locator('h1').first()).toContainText('委托与执行档案')
  await page.getByTestId('open-archive-directory').click()
  await page.getByTestId('archive-directory-search').fill('成交记录')
  await page.locator('.directory-entry').click()
  await expect(page).toHaveURL(/\/archive\/module\/trade-fills$/)
  await expect(page.locator('h1').first()).toContainText('真实成交档案')
  await expect(page.locator('[data-module-id="trade-fills"] .record-headline').first()).toBeVisible()
  await page.getByTestId('open-archive-directory').click()
  await page.getByTestId('archive-directory-search').fill('交易驾驶舱')
  await page.locator('.directory-entry').click()
  await expect(page.locator('[data-module-id="trade-dashboard"]')).toBeVisible()
  await page.getByTestId('open-archive-directory').click()
  await page.getByTestId('archive-directory-search').fill('持仓与估值')
  await page.locator('.directory-entry').click()
  await expect(page).toHaveURL(/\/archive\/module\/trade-positions$/)
  await expect(page.getByText('持仓总市值', { exact: true })).toBeVisible()
  await expect(page.getByText('账户总权益', { exact: true })).toHaveCount(0)
})
