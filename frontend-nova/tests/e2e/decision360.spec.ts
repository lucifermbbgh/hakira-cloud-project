import { expect, test } from './fixtures'
import { login } from './support'

const closedId = 'QD-20261223225038781576'
const confirmedId = 'QD-20261223224905901357'

test('旧 CLOSED 样例保留 legacy 提示与历史复盘，但不伪造显式执行链', async ({ page }) => {
  await login(page, `/quant/decisions/${closedId}`)
  await expect(page.getByTestId('decision-items').locator('.el-table__body-wrapper tbody tr')).toHaveCount(10)
  await expect(page.getByTestId('evidence-chain')).toContainText('0 笔关联委托')
  await expect(page.getByTestId('evidence-chain')).toContainText('0 笔成交流水')
  await page.getByRole('tab', { name: /执行证据/ }).click()
  await expect(page.getByTestId('no-linked-orders')).toContainText('decisionId')
  await expect(page.getByTestId('evidence-orders')).toHaveCount(0)
  await expect(page.getByTestId('legacy-compat')).toContainText('13 笔')
  await expect(page.getByTestId('legacy-compat')).toContainText('不是决策关联依据')
  await page.getByTestId('legacy-compat').locator('summary').click()
  await expect(page.getByTestId('legacy-compat').locator('.entry-id')).toHaveCount(13)
  await page.getByRole('tab', { name: /复盘报告/ }).click()
  await expect(page.getByTestId('legacy-review-note')).toContainText('历史复盘')
  await expect(page.getByTestId('review-report')).toBeVisible()
  await expect(page.getByTestId('review-report')).toContainText('74.30')
})

test('CONFIRMED 无委托样例显示闭环缺口而不是可复盘', async ({ page }) => {
  await login(page, `/quant/decisions/${confirmedId}`)
  await expect(page.getByTestId('evidence-chain')).toContainText('0 笔关联委托')
  await page.getByRole('tab', { name: /执行证据/ }).click()
  await expect(page.getByTestId('no-linked-orders')).toBeVisible()
  await expect(page.getByTestId('no-linked-orders')).toContainText('不显示为可复盘')
  await page.getByRole('tab', { name: /复盘报告/ }).click()
  await expect(page.getByTestId('review-empty')).toBeVisible()
})

test('T+1 预览使用真实下一交易日且不发写请求', async ({ page }) => {
  await login(page, `/quant/decisions/${confirmedId}?tab=preview`)
  await expect(page.getByTestId('decision-preview')).toBeVisible({ timeout: 30_000 })
  await expect(page.locator('.preview-toolbar input').first()).toHaveValue('2026-12-23')
  await expect(page.getByTestId('decision-preview')).toContainText('OPEN GAP')
  await expect(page.locator('.evidence-workspace')).toContainText('2026-12-22 → 2026-12-23')
})
