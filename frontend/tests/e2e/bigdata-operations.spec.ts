import { expect, test } from '@playwright/test'
import type { Page, Response } from '@playwright/test'

import { statusLabel } from '../../src/utils/statusMaps'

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
    return response
  }
  const body = await readApi(page, path)
  expect(body.resultCode ?? body.code).toBe(0)
  return response
}

test('B0 数据底座流作业、DLQ、快照质量与日终账本只读验收', async ({ page }) => {
  const errors: string[] = []
  const writes: string[] = []
  const downstream: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  page.on('console', (message) => { if (message.type() === 'error') errors.push(message.text()) })
  page.on('request', (request) => {
    if (/localhost:(9010|9020|9030|9040|9045|8085|8086)/.test(request.url())) downstream.push(request.url())
    if (!['GET', 'OPTIONS'].includes(request.method()) && !request.url().endsWith('/login')) writes.push(`${request.method()} ${request.url()}`)
  })

  await page.goto('/realtime/bigdata')
  await page.locator('input[autocomplete="username"]').fill('admin')
  await page.locator('input[autocomplete="current-password"]').fill('admin123')
  await waitForApi(page, '/login', () => page.getByRole('button', { name: '登 录' }).click())
  await waitForApi(page, '/quant/bigdata/stream/jobs', () => page.goto('/realtime/bigdata'))
  await expect(page.getByRole('heading', { name: '数据底座运行状态' })).toBeVisible()
  const liveBody = await readApi(page, '/quant/bigdata/stream/runs?status=RUNNING&limit=100')
  const dlqBody = await readApi(page, '/quant/bigdata/stream/dlq?status=OPEN&limit=50')
  const snapshotBody = await readApi(page, '/quant/bigdata/snapshots?limit=20')
  const pipelineBody = await readApi(page, '/quant/bigdata/pipeline-runs?limit=20')

  expect(liveBody.resultCode).toBe(0)
  expect(liveBody.data.items.length).toBeGreaterThan(0)
  const live = liveBody.data.items[0]
  await expect(page.locator('.metric-card').filter({ hasText: 'LIVE 作业' })).toContainText('执行中')
  await expect(page.locator('.metric-card').filter({ hasText: 'Checkpoint / 新鲜度' })).toContainText(String(live.checkpointNo))
  await expect(page.getByText(live.runId, { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('link', { name: 'B0 验收报告' })).toHaveAttribute('href', /PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT\.md/)

  await page.getByRole('tab', { name: '异常事件 / DLQ', exact: true }).click()
  await expect(page.locator('.panel-title').filter({ hasText: '异常事件' })).toContainText(`真实 total ${dlqBody.data.total}`)
  if (dlqBody.data.items.length) {
    await expect(page.getByRole('tabpanel', { name: '异常事件 / DLQ' }).locator('.el-table__body tbody tr').first()).toContainText(dlqBody.data.items[0].reasonCode)
  }

  await page.getByRole('tab', { name: '快照与质量', exact: true }).click()
  const snapshot = snapshotBody.data.items[0]
  expect(snapshotBody.resultCode).toBe(0)
  expect(snapshotBody.data.items.length).toBeGreaterThan(0)
  await expect(page.locator('main')).toContainText(snapshot.checksum)
  await expect(page.locator('main')).toContainText(statusLabel(snapshot.qualityStatus))
  const snapshotDetailPending = page.waitForResponse((response) => new URL(response.url()).pathname === `/quant/bigdata/snapshots/${snapshot.snapshotId}`)
  await page.getByRole('button', { name: '血缘', exact: true }).first().click()
  await snapshotDetailPending
  const snapshotDetailBody = await readApi(page, `/quant/bigdata/snapshots/${snapshot.snapshotId}`)
  const snapshotDrawer = page.getByRole('dialog', { name: '快照血缘与来源' })
  await expect(snapshotDrawer).toBeVisible()
  await expect(snapshotDrawer).toContainText('DERIVED_FROM')
  await expect(snapshotDrawer).toContainText('AGGREGATES')
  expect(snapshotDetailBody.data.lineage.length).toBeGreaterThan(0)
  await snapshotDrawer.locator('.el-drawer__close-btn').click()

  await page.getByRole('tab', { name: '日终账本', exact: true }).click()
  const pipeline = pipelineBody.data.items.find((item: { pipelineDefinitionId: string }) => item.pipelineDefinitionId === 'P3_B0_DAILY_CLOSE')
  expect(pipeline).toBeTruthy()
  await expect(page.locator('main')).toContainText(pipeline.runId)
  await expect(page.locator('main')).toContainText(`最近日终：${pipelineBody.data.items[0].status} · attempt ${pipelineBody.data.items[0].attempt}`)
  const pipelineDetailPending = page.waitForResponse((response) => new URL(response.url()).pathname === `/quant/bigdata/pipeline-runs/${pipeline.runId}`)
  await page.locator('.el-table__body tbody tr').filter({ hasText: pipeline.runId }).getByRole('button', { name: 'Attempts', exact: true }).click()
  await pipelineDetailPending
  const pipelineDetailBody = await readApi(page, `/quant/bigdata/pipeline-runs/${pipeline.runId}`)
  const pipelineDrawer = page.getByRole('dialog', { name: '日终运行 Attempts' })
  await expect(pipelineDrawer).toBeVisible()
  await expect(pipelineDrawer.locator('.el-table__body tbody tr')).toHaveCount(pipelineDetailBody.data.attempts.length)
  const outputSnapshotId = pipelineDetailBody.data.attempts.find((attempt: { outputSnapshotId?: string }) => attempt.outputSnapshotId)?.outputSnapshotId
  expect(outputSnapshotId).toBeTruthy()
  await expect(pipelineDrawer).toContainText(outputSnapshotId)
  await page.screenshot({ path: 'test-results/bigdata-operations.png' })

  expect(writes).toEqual([])
  expect(downstream).toEqual([])
  expect(errors).toEqual([])
})
