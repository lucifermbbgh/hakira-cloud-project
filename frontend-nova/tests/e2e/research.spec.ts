import { expect, test } from './fixtures'
import { login } from './support'

test('行业成员与真实单股指标快照', async ({ page }) => {
  await login(page, '/quant/research/catalog')
  await expect(page.getByTestId('industry-list').locator('button')).toHaveCount(7)
  await expect(page.getByTestId('metric-values').locator('.metric-card')).toHaveCount(9)
  await expect(page.getByTestId('metric-catalog').locator('.el-table__body-wrapper tbody tr')).toHaveCount(9)
  await expect(page.getByTestId('metric-values')).toContainText('TREND_STRENGTH')
})

test('规则蓝图保留真实版本、条件和权重', async ({ page }) => {
  await login(page, '/quant/research/rules?ruleId=QR-MED-SCORE-V1')
  await expect(page.getByTestId('rule-detail')).toBeVisible()
  await expect(page.getByTestId('rule-detail')).toContainText('QR-MED-SCORE-V1')
  await expect(page.getByTestId('rule-detail')).toContainText('TREND_STRENGTH')
  await expect(page.locator('.page-stack')).toContainText('READ ONLY')
})

test('运行历史与逐项指标结果来自同一真实 runId', async ({ page }) => {
  await login(page, '/quant/research/runs?ruleId=QR-MED-SCORE-V1')
  await expect(page.getByTestId('run-detail')).toBeVisible()
  await expect(page.getByTestId('selected-run-id')).not.toBeEmpty()
  await expect(page.getByTestId('run-results').locator('.el-table__body-wrapper tbody tr').first()).toBeVisible()
  await page.getByTestId('run-results').locator('.el-table__expand-icon').first().click()
  await expect(page.locator('.result-detail').first()).toContainText('TREND_STRENGTH')
})

test('决策统计与档案进入同一真实 Decision 360', async ({ page }) => {
  await login(page, '/quant/research/decisions')
  await expect(page.getByTestId('decision-stats')).toBeVisible()
  await expect(page.getByTestId('decision-table')).toContainText('QD-20261223225038781576')
  await page.getByTestId('decision-link').filter({ hasText: 'QD-20261223225038781576' }).click()
  await expect(page).toHaveURL(/\/quant\/decisions\/QD-20261223225038781576$/)
  await expect(page.getByTestId('decision-360')).toContainText('QD-20261223225038781576')
})
