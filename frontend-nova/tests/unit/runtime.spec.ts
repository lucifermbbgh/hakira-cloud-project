import { describe, expect, it } from 'vitest'

import { getLiveStreamJob, isTestEvidence } from '@/api/bigdata'
import { toQuantDecisionDetail, toQuantRule, toQuantRunDetail } from '@/api/quant'
import { expectRecordArray } from '@/api/runtime'
import { toTradeOrderDetail } from '@/api/trade'

describe('runtime response adapters', () => {
  it('preserves rule conditions and weights', () => {
    const rule = toQuantRule({ ruleId: 'QR-1', ruleName: 'Rule', ruleType: 'SCORE', logicOp: 'AND', version: 3, items: [{ metricCode: 'ROC20', weight: 0.25 }] })
    expect(rule.ruleType).toBe('SCORE')
    expect(rule.version).toBe(3)
    expect(rule.items[0]).toMatchObject({ metricCode: 'ROC20', weight: 0.25 })
  })

  it('keeps nested run result evidence', () => {
    const detail = toQuantRunDetail({ run: { runId: 'RUN-1', ruleId: 'QR-1', hitCount: 1 }, results: [{ rankNo: 1, code: '600000', triggered: true, detail: { logic: 'AND', items: [{ metricCode: 'ROC20', value: 0.12, percentile: 0.8 }] } }] })
    expect(detail.run.runId).toBe('RUN-1')
    expect(detail.results[0]?.detail.items[0]).toMatchObject({ value: 0.12, percentile: 0.8 })
  })

  it('distinguishes a missing review from an empty object', () => {
    expect(toQuantDecisionDetail({ decision: { decisionId: 'QD-1' }, items: [], review: null }).review).toBeNull()
    const detail = toQuantDecisionDetail({ decision: { decisionId: 'QD-1' }, items: [], review: { reviewId: 'REV-1', netPnl: 74.3, detail: { orderCount: 13, fillCount: 12, items: [] } } })
    expect(detail.review).toMatchObject({ reviewId: 'REV-1', orderCount: 13, fillCount: 12 })
  })

  it('keeps voucher identifiers from order fills', () => {
    const order = toTradeOrderDetail({ orderId: 'ORD-1', strategy: 'QD-1', fills: [{ fillId: 'FILL-1', entryId: 'ENTRY-1', voucherNo: 'PZ-1', amount: '100.20' }] })
    expect(order.strategy).toBe('QD-1')
    expect(order.fills[0]).toMatchObject({ entryId: 'ENTRY-1', voucherNo: 'PZ-1', amount: '100.20' })
  })

  it('marks explicit TEST evidence without hiding its raw status', () => {
    const item = { eventId: 'TEST-DLQ-001', ingestRunId: 'RUN-1' }
    expect(isTestEvidence(item as never)).toBe(true)
    expect(isTestEvidence({ ...item, eventId: 'CONTEST-001' } as never)).toBe(false)
  })

  it('uses the LIVE attempt for platform status instead of a newer REPLAY cancellation', () => {
    const summary = {
      jobs: [{ runId: 'REPLAY-1', runMode: 'REPLAY', status: 'CANCELLED' }],
      runs: { items: [{ runId: 'REPLAY-1', runMode: 'REPLAY', status: 'CANCELLED' }, { runId: 'LIVE-1', runMode: 'LIVE', status: 'RUNNING' }] },
    }
    expect(getLiveStreamJob(summary as never)?.runId).toBe('LIVE-1')
  })

  it('rejects malformed list responses', () => {
    expect(() => expectRecordArray({ items: [] }, '列表')).toThrow('列表格式不正确')
  })
})
