import { beforeEach, describe, expect, it, vi } from 'vitest'

import {
  ackFinding,
  getAuditFindings,
  getAuditLogs,
  getAuditRules,
  getAuditStats,
  getAuditTrace,
  runAuditRules,
} from '@/api/audit'
import { request } from '@/api/http'
import { statusLabel, statusType } from '@/utils/statusMaps'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('审计 API 适配', () => {
  beforeEach(() => requestMock.mockReset())

  it('适配规则蛇形字段和启用标记', async () => {
    requestMock.mockResolvedValue([
      { rule_code: 'BIG_AMOUNT', rule_name: '大额成交', severity: 'MEDIUM', entity_type: 'TRADE_FILL', enabled: 1 },
      { ruleCode: 'CUSTOM', ruleName: '自定义', severity: 'LOW', entityType: 'ENTRY', enabled: 0 },
    ])
    const rules = await getAuditRules()
    expect(rules).toEqual([
      { ruleCode: 'BIG_AMOUNT', ruleName: '大额成交', severity: 'MEDIUM', entityType: 'TRADE_FILL', enabled: true },
      { ruleCode: 'CUSTOM', ruleName: '自定义', severity: 'LOW', entityType: 'ENTRY', enabled: false },
    ])
  })

  it('适配看板统计、趋势和最近跑批', async () => {
    requestMock.mockResolvedValue({
      totalFindings: 3,
      openFindings: 2,
      statusCounts: { OPEN: 2, RESOLVED: 1 },
      openBySeverity: [{ severity: 'CRITICAL', cnt: 2 }],
      openByRule: [{ ruleCode: 'NEGATIVE_CASH', ruleName: '现金为负', cnt: 2 }],
      trend: [{ day: '2026-12-08', cnt: 2 }],
      lastRun: { runId: 'R1', ruleCount: 8, hitCount: 2, newCount: 1, startTime: '2026-12-08T10:00:00', status: 'DONE' },
      recentRuns: [{ run_id: 'R1', rule_count: 8, hit_count: 2, new_count: 1, start_time: '2026-12-08T10:00:00', status: 'DONE' }],
    })
    const stats = await getAuditStats()
    expect(stats.statusCounts).toEqual({ OPEN: 2, RESOLVED: 1 })
    expect(stats.openBySeverity[0]).toEqual({ severity: 'CRITICAL', count: 2 })
    expect(stats.openByRule[0]?.count).toBe(2)
    expect(stats.trend[0]).toEqual({ day: '2026-12-08', count: 2 })
    expect(stats.lastRun?.runId).toBe('R1')
    expect(stats.recentRuns[0]?.runId).toBe('R1')
  })

  it('命中查询保留限量参数并转换字符串 ID', async () => {
    requestMock.mockResolvedValue([{
      finding_id: 1234567890,
      rule_code: 'CROSS_PERIOD',
      rule_name: '跨期',
      entity_type: 'TRADE_FILL',
      entity_id: 'FILL-1',
      status: 'OPEN',
      first_seen: '2026-12-08T09:00:00',
      last_seen: '2026-12-08T10:00:00',
    }])
    const findings = await getAuditFindings({ status: 'OPEN', limit: 50 })
    expect(requestMock).toHaveBeenCalledWith({ url: '/audit/findings', method: 'GET', params: { status: 'OPEN', limit: 50 } })
    expect(findings[0]?.findingId).toBe('1234567890')
    expect(findings[0]?.entityId).toBe('FILL-1')
  })

  it('处置使用路径与 query 参数并支持空备注', async () => {
    requestMock.mockResolvedValue(1)
    await expect(ackFinding('F/1', 'RESOLVED', '')).resolves.toBe(1)
    expect(requestMock).toHaveBeenCalledWith({
      url: '/audit/findings/F%2F1/ack',
      method: 'POST',
      params: { status: 'RESOLVED', note: undefined },
    })
  })

  it('手动跑批适配本轮统计', async () => {
    requestMock.mockResolvedValue({ runId: 'R2', ruleCount: 8, hitCount: 4, newCount: 2, openCount: 6, status: 'PARTIAL', operator: 'admin' })
    const result = await runAuditRules()
    expect(result).toEqual({ runId: 'R2', ruleCount: 8, hitCount: 4, newCount: 2, openCount: 6, status: 'PARTIAL', operator: 'admin' })
  })

  it('日志分页和追溯使用真实契约', async () => {
    requestMock.mockResolvedValueOnce({ items: [{ logId: 1 }], total: 21 })
    await expect(getAuditLogs({ page: 2, size: 20 })).resolves.toEqual({ items: [{ logId: 1 }], total: 21, page: 2, size: 20 })
    expect(requestMock).toHaveBeenNthCalledWith(1, { url: '/audit/logs/page', method: 'GET', params: { page: 2, size: 20 } })

    requestMock.mockResolvedValueOnce({ entryId: 'E/1', lines: [] })
    await getAuditTrace('E/1')
    expect(requestMock).toHaveBeenNthCalledWith(2, { url: '/audit/trace/E%2F1', method: 'GET' })
  })
})

describe('审计状态展示', () => {
  it('覆盖真实处置、跑批与严重度状态', () => {
    expect(statusLabel('ACK')).toBe('已确认')
    expect(statusLabel('FALSE_POSITIVE')).toBe('误报')
    expect(statusLabel('DONE')).toBe('已完成')
    expect(statusType('PARTIAL')).toBe('warning')
    expect(statusType('CRITICAL')).toBe('danger')
  })
})
