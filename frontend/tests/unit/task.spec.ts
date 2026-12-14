import { beforeEach, describe, expect, it, vi } from 'vitest'

import { getReconciliationResults, getReconciliationRuns, runReconciliation } from '@/api/task'
import { request } from '@/api/http'
import { statusLabel, statusType } from '@/utils/statusMaps'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('批处理对账 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('适配运行历史与手动运行结果', async () => {
    const run = { runId: 'RECON-1', startTime: '2026-12-10T08:45:50+00:00', endTime: '2026-12-10T08:45:50+00:00', ruleCount: 4, hitCount: 0, status: 'DONE' }
    requestMock.mockResolvedValueOnce([run])
    await expect(getReconciliationRuns()).resolves.toEqual([run])
    requestMock.mockResolvedValueOnce(run)
    await expect(runReconciliation()).resolves.toEqual(run)
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/task/reconciliation/run', method: 'POST' })
  })

  it('按 runId 查询规则结果并兼容蛇形字段', async () => {
    requestMock.mockResolvedValue([{ rule_code: 'R01', rule_name: '凭证借贷不平', status: 'PASS', hit_count: 0, detail: '无异常', created_at: '2026-12-10T08:45:50+00:00' }])
    const results = await getReconciliationResults('RECON-1')
    expect(requestMock).toHaveBeenCalledWith({ url: '/task/reconciliation/results', method: 'GET', params: { runId: 'RECON-1' } })
    expect(results[0]).toEqual({ ruleCode: 'R01', ruleName: '凭证借贷不平', status: 'PASS', hitCount: 0, detail: '无异常', createdAt: '2026-12-10T08:45:50+00:00' })
    expect(statusLabel('PASS')).toBe('通过')
    expect(statusType('PASS')).toBe('success')
  })
})
