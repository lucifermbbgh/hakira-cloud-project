import { beforeEach, describe, expect, it, vi } from 'vitest'

import { request } from '@/api/http'
import { getDlq, getPipelineRunDetail, getPipelineRuns, getQuality, getSnapshotDetail, getSnapshots, getStreamJobs, getStreamRuns } from '@/api/bigdata'

vi.mock('@/api/http', () => ({ request: vi.fn() }))
const requestMock = vi.mocked(request)

describe('B0 数据底座只读 API', () => {
  beforeEach(() => requestMock.mockReset())

  it('流作业与运行筛选保留 checkpoint、stale 和实际 total', async () => {
    requestMock.mockResolvedValueOnce([{ runId: 'SJR-1', jobCode: 'STREAM_INGEST_NORMALIZE', attempt: 2, status: 'CANCELLED', checkpointNo: 4, checkpointAt: '2026-12-26T10:00:00', stale: true }])
    const jobs = await getStreamJobs()
    expect(jobs[0]).toMatchObject({ runId: 'SJR-1', status: 'CANCELLED', checkpointNo: 4, stale: true })

    requestMock.mockResolvedValueOnce({ items: [{ runId: 'SJR-2', runMode: 'LIVE', status: 'RUNNING', checkpointNo: 9, heartbeatAt: '2026-12-26T10:01:00', stale: false }], limit: 50, total: 1 })
    const runs = await getStreamRuns({ status: 'RUNNING', limit: 50 })
    expect(runs.items[0]).toMatchObject({ runId: 'SJR-2', checkpointNo: 9, stale: false })
    expect(runs.total).toBe(1)
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/stream/runs', method: 'GET', params: { status: 'RUNNING', limit: 50 } })
  })

  it('DLQ、快照及血缘适配真实字段', async () => {
    requestMock.mockResolvedValueOnce({ items: [{ dlqId: 8, eventId: 'TEST-BAD-5', reasonCode: 'EVENT_TIME_FUTURE', reasonDetail: '未来时间', topic: 'trade-events', partitionNo: 0, kafkaOffset: 55, status: 'OPEN' }], limit: 50, total: 7 })
    const dlq = await getDlq({ status: 'OPEN', limit: 50 })
    expect(dlq.items[0]).toMatchObject({ dlqId: 8, eventId: 'TEST-BAD-5', reasonCode: 'EVENT_TIME_FUTURE', kafkaOffset: 55 })
    expect(dlq.total).toBe(7)
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/stream/dlq', method: 'GET', params: { status: 'OPEN', limit: 50 } })

    const snapshot = { snapshotId: 'SNP-1', snapshotType: 'STREAM_EVENT_DAILY', targetDate: '2026-12-25', asOf: '2026-12-26T12:06:47.000', rowCount: 2, checksum: 'a2fec916', qualityStatus: 'WARN', status: 'PUBLISHED' }
    requestMock.mockResolvedValueOnce({ items: [snapshot], limit: 20, total: 4 })
    const snapshots = await getSnapshots({ type: 'STREAM_EVENT_DAILY', tradeDate: '2026-12-25', limit: 20 })
    expect(snapshots.items[0]).toMatchObject({ asOf: '2026-12-26T12:06:47.000', checksum: 'a2fec916', qualityStatus: 'WARN' })
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/snapshots', method: 'GET', params: { type: 'STREAM_EVENT_DAILY', tradeDate: '2026-12-25', limit: 20 } })

    requestMock.mockResolvedValueOnce({ ...snapshot, sourceRefsJson: { table: 'stream_event_record' }, lineage: [{ lineageId: 10, targetType: 'SNAPSHOT', targetId: 'SNP-1', sourceType: 'RUN', sourceId: 'QPR-1', relation: 'DERIVED_FROM', jobCode: 'DAILY_STREAM_CLOSE', runId: 'QPR-1' }] })
    const detail = await getSnapshotDetail('SNP/1')
    expect(detail.sourceRefsJson).toEqual({ table: 'stream_event_record' })
    expect(detail.lineage[0]).toMatchObject({ sourceType: 'RUN', sourceId: 'QPR-1', relation: 'DERIVED_FROM' })
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/snapshots/SNP%2F1', method: 'GET' })
  })

  it('质量结果与日终筛选使用真实参数', async () => {
    requestMock.mockResolvedValueOnce({ items: [{ resultId: 10, dataset: 'STREAM_EVENT_DAILY', targetDate: '2026-12-25', ruleCode: 'AS_OF_RANGE_VALID', severity: 'HIGH', status: 'PASS', checkedCount: 1, failedCount: 0, asOf: '2026-12-26T12:06:47.000' }], limit: 50, total: 1 })
    const quality = await getQuality({ dataset: 'STREAM_EVENT_DAILY', targetDate: '2026-12-25', limit: 50 })
    expect(quality.items[0]).toMatchObject({ ruleCode: 'AS_OF_RANGE_VALID', severity: 'HIGH', checkedCount: 1, failedCount: 0 })
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/quality', method: 'GET', params: { dataset: 'STREAM_EVENT_DAILY', targetDate: '2026-12-25', limit: 50 } })

    requestMock.mockResolvedValueOnce({ items: [{ runId: 'QPR-1', pipelineDefinitionId: 'P3_B0_DAILY_CLOSE', stage: 'STREAM_DAILY_CLOSE', status: 'SUCCESS', attempt: 4, dataCutoff: '2026-12-26T12:06:47.000' }], limit: 20, total: 3 })
    const runs = await getPipelineRuns({ pipelineDefinitionId: 'P3_B0_DAILY_CLOSE', tradeDate: '2026-12-25', limit: 20 })
    expect(runs.items[0]).toMatchObject({ runId: 'QPR-1', attempt: 4, status: 'SUCCESS' })
    expect(requestMock).toHaveBeenLastCalledWith({ url: '/quant/bigdata/pipeline-runs', method: 'GET', params: { pipelineDefinitionId: 'P3_B0_DAILY_CLOSE', tradeDate: '2026-12-25', limit: 20 } })
  })

  it('日终详情保留逐次 attempt、输出快照和 metrics', async () => {
    requestMock.mockResolvedValue({
      runId: 'QPR-1', pipelineDefinitionId: 'P3_B0_DAILY_CLOSE', status: 'SUCCESS', attempt: 4,
      attempts: [
        { attemptId: 'QPA-1', attempt: 1, status: 'SUCCESS', outputSnapshotId: 'SNP-1', metrics: { durationMs: 108612, snapshotReused: false } },
        { attemptId: 'QPA-2', attempt: 2, status: 'SUCCESS', outputSnapshotId: 'SNP-1', metrics: { durationMs: 8164, snapshotReused: true } },
      ],
    })
    const detail = await getPipelineRunDetail('QPR/1')
    expect(detail.attempts).toHaveLength(2)
    expect(detail.attempts[0]).toMatchObject({ attempt: 1, outputSnapshotId: 'SNP-1', metrics: { snapshotReused: false } })
    expect(detail.attempts[1]?.metrics).toMatchObject({ durationMs: 8164, snapshotReused: true })
    expect(requestMock).toHaveBeenCalledWith({ url: '/quant/bigdata/pipeline-runs/QPR%2F1', method: 'GET' })
  })
})
